package com.example.datn.service;
import com.example.datn.dto.*;
import com.example.datn.entity.*;
import com.example.datn.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class HoaDonAdminService {
    private final HoaDonRepository hoaDonRepository;
    private final HoaDonChiTietRepository hoaDonChiTietRepository;
    private final SanPhamChiTietRepository sanPhamChiTietRepository;
    private final GiamGiaRepository giamGiaRepository;
    private final NhanVienRepository nhanVienRepository;
    private final GiamGiaService giamGiaService;

    // 5 trạng thái chuẩn theo CK_HoaDon_TrangThai trong SQL Server
    public static final String CHO_XAC_NHAN = "Chờ xác nhận";
    public static final String DA_XAC_NHAN = "Đã xác nhận";
    public static final String DANG_GIAO_HANG = "Đang giao hàng";
    public static final String DA_HOAN_THANH = "Đã hoàn thành";
    public static final String DA_HUY = "Đã hủy";

    private static final Set<String> VALID_STATUSES = Set.of(
            CHO_XAC_NHAN, DA_XAC_NHAN, DANG_GIAO_HANG, DA_HOAN_THANH, DA_HUY
    );

    private static final BigDecimal FREE_SHIP_THRESHOLD = new BigDecimal("10000000");
    private static final DateTimeFormatter LOG_TIME_FMT = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    // Danh sách hóa đơn (Mặc định ngày hôm nay nếu không truyền ngày và tất cả=false)
    @Transactional(readOnly = true)
    public List<HoaDonResponse> searchOrders(String keyword, String trangThai, String trangThaiThanhToan,
                                             String hinhThucMuaHang, LocalDate tuNgay, LocalDate denNgay,
                                             boolean tatCaNgay) {
        LocalDateTime start = null;
        LocalDateTime end = null;

        if (!tatCaNgay) {
            LocalDate from = (tuNgay != null) ? tuNgay : LocalDate.now();
            LocalDate to = (denNgay != null) ? denNgay : (tuNgay != null ? tuNgay : LocalDate.now());
            start = from.atStartOfDay();
            end = to.plusDays(1).atStartOfDay();
        } else {
            if (tuNgay != null) start = tuNgay.atStartOfDay();
            if (denNgay != null) end = denNgay.plusDays(1).atStartOfDay();
        }

        String cleanKey = keyword != null ? keyword.trim() : null;
        List<HoaDon> orders = hoaDonRepository.searchAdminOrders(
                cleanKey, trangThai, trangThaiThanhToan, hinhThucMuaHang, start, end
        );

        // Chỉ hiển thị hóa đơn POS đã thanh toán; phiếu giữ hàng chưa thanh toán
        // vẫn được lưu nội bộ trong HoaDon/HoaDonChiTiet để quản lý tồn kho.
        return orders.stream()
                .filter(this::shouldShowInAdminInvoiceList)
                .map(h -> toResponse(h, List.of()))
                .toList();
    }

    private boolean shouldShowInAdminInvoiceList(HoaDon h) {
        String code = h.getMaHoaDon() == null ? "" : h.getMaHoaDon().trim();
        String form = h.getHinhThucMuaHang() == null ? "" : h.getHinhThucMuaHang().trim();
        boolean isPos = code.regionMatches(true, 0, "POS", 0, 3)
                || "Tại quầy".equalsIgnoreCase(form);

        if (!isPos) return true;

        String paymentStatus = h.getTrangThaiThanhToan();
        return paymentStatus != null
                && "Đã thanh toán".equalsIgnoreCase(paymentStatus.trim());
    }

    // Xem chi tiết 1 hóa đơn kèm danh sách sản phẩm
    @Transactional(readOnly = true)
    public HoaDonResponse getDetail(Integer id) {
        HoaDon h = hoaDonRepository.findDetailById(id)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy hóa đơn ID: " + id));
        List<HoaDonChiTiet> items = hoaDonChiTietRepository.findByOrderIds(List.of(id));
        return toResponse(h, items);
    }

    // Chuyển trạng thái hóa đơn sử dụng tryDeduct & hoanKho nguyên tử của SanPhamChiTietRepository
    @Transactional
    public HoaDonResponse updateStatus(Integer id, CapNhatTrangThaiHoaDonRequest req) {
        String moi = req.trangThaiMoi();
        if (moi == null || !VALID_STATUSES.contains(moi)) {
            throw new RuntimeException("Trạng thái không hợp lệ với CSDL: " + moi);
        }

        HoaDon h = hoaDonRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy hóa đơn ID: " + id));
        String cu = h.getTrangThai();
        boolean posDraft = isPosDraft(h);

        if (cu.equals(moi)) return getDetail(id);
        // Phiếu giữ hàng POS chỉ được hoàn tất tại màn hình bán hàng tại quầy;
        // tại Quản lý hóa đơn chỉ cho phép hủy để hoàn lại số lượng đã giữ.
        if (posDraft && !DA_HUY.equals(moi)) {
            throw new IllegalArgumentException(
                    "Hóa đơn POS đang giữ hàng chỉ được thanh toán tại màn hình bán hàng hoặc hủy."
            );
        }
        // Không đưa đơn QR chưa thanh toán sang xử lý/giao hàng để tránh bỏ qua tự hủy.
        if (ThanhToanService.QR.equals(h.getPhuongThucThanhToan())
                && ThanhToanService.CHO_THANH_TOAN.equals(h.getTrangThaiThanhToan())
                && !DA_HUY.equals(moi)) {
            throw new RuntimeException("Đơn QR chưa thanh toán, không thể chuyển sang trạng thái xử lý");
        }
        if (DA_HOAN_THANH.equals(cu) || DA_HUY.equals(cu)) {
            throw new RuntimeException("Hóa đơn đã ở trạng thái kết thúc (" + cu + "), không thể chuyển trạng thái!");
        }

        List<HoaDonChiTiet> items = hoaDonChiTietRepository.findByOrderIds(List.of(id));

        // Quy ước tồn kho: kho đã bị trừ NGAY khi khách đặt hàng (DonHangService.dat),
        // nên "Chờ xác nhận" -> "Đã xác nhận" KHÔNG trừ kho thêm lần nữa.

        // Chuyển sang "Đã hủy": hoàn kho đúng 1 lần cho mọi trạng thái đang giữ hàng
        // (Chờ xác nhận, Đã xác nhận, Đang giao hàng).
        if (DA_HUY.equals(moi)) {
            if (posDraft) {
                // Hàng POS đã được trừ ngay khi thêm vào giỏ; chỉ hoàn lại số lượng giữ.
                // Voucher của phiếu giữ hàng chưa bị trừ lượt nên không hoàn lượt.
                hoanKhoTheoDon(items);
            } else {
                if (CHO_XAC_NHAN.equals(cu) || DA_XAC_NHAN.equals(cu) || DANG_GIAO_HANG.equals(cu)) {
                    hoanKhoTheoDon(items);
                }
                if (h.getGiamGia() != null) {
                    giamGiaRepository.hoanLuot(h.getGiamGia().getId());
                }
            }
        }

        // 3. Chuyển sang "Đã hoàn thành": Tự động đổi sang Đã thanh toán
        if (DA_HOAN_THANH.equals(moi) && "Chưa thanh toán".equals(h.getTrangThaiThanhToan())) {
            h.setTrangThaiThanhToan("Đã thanh toán");
        }

        if (req.idNhanVien() != null && h.getNhanVien() == null) {
            nhanVienRepository.findById(req.idNhanVien()).ifPresent(h::setNhanVien);
        }

        h.setTrangThai(moi);
        appendLog(h, "Đổi TT: " + cu + " -> " + moi + (req.lyDoGhiChu() != null && !req.lyDoGhiChu().isBlank() ? " (" + req.lyDoGhiChu().trim() + ")" : ""));
        hoaDonRepository.save(h);

        return getDetail(id);
    }

    // Sửa thông tin giao hàng & số lượng sản phẩm khi đang "Chờ xác nhận" (Video [27:58 - 28:45])
    @Transactional
    public HoaDonResponse updateOrderInfo(Integer id, CapNhatThongTinHoaDonRequest req) {
        HoaDon h = hoaDonRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy hóa đơn ID: " + id));

        if (isPosDraft(h)) {
            throw new IllegalArgumentException(
                    "Hóa đơn POS đang giữ hàng chỉ được chỉnh sửa tại màn hình bán hàng tại quầy."
            );
        }
        if (!CHO_XAC_NHAN.equals(h.getTrangThai())) {
            throw new IllegalArgumentException("Chỉ được phép chỉnh sửa hóa đơn khi đang ở trạng thái 'Chờ xác nhận'!");
        }

        StringBuilder logBuilder = new StringBuilder();

        if (req.tenNguoiNhan() != null && !req.tenNguoiNhan().isBlank()) {
            h.setTenNguoiNhan(req.tenNguoiNhan().trim());
        }
        if (req.sdtNguoiNhan() != null && !req.sdtNguoiNhan().isBlank()) {
            h.setSdtNguoiNhan(req.sdtNguoiNhan().trim());
        }
        if (req.diaChiGiaoHang() != null && !req.diaChiGiaoHang().isBlank()
                && !req.diaChiGiaoHang().trim().equals(h.getDiaChiGiaoHang())) {
            h.setDiaChiGiaoHang(req.diaChiGiaoHang().trim());
            logBuilder.append("Đổi địa chỉ giao; ");
        }

        List<HoaDonChiTiet> currentItems = hoaDonChiTietRepository.findByOrderIds(List.of(id));

        // Cập nhật số lượng sản phẩm nếu có truyền lên
        if (req.items() != null && !req.items().isEmpty()) {
            for (CapNhatThongTinHoaDonRequest.ItemUpdate itemReq : req.items()) {
                if (itemReq.soLuongMoi() == null || itemReq.soLuongMoi() < 1) {
                    throw new IllegalArgumentException("Số lượng mỗi sản phẩm trong đơn phải ít nhất là 1!");
                }
                HoaDonChiTiet detail = currentItems.stream()
                        .filter(c -> c.getId().equals(itemReq.idHoaDonChiTiet()))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy dòng chi tiết ID: " + itemReq.idHoaDonChiTiet()));

                int cu = detail.getSoLuong();
                int moi = itemReq.soLuongMoi();
                if (cu != moi) {
                    Integer idSpct = detail.getSanPhamChiTiet().getId();
                    // Kho đã trừ theo số lượng cũ lúc đặt hàng -> chỉ trừ/hoàn phần chênh lệch
                    if (moi > cu) {
                        if (sanPhamChiTietRepository.tryDeduct(idSpct, moi - cu) == 0) {
                            throw new IllegalArgumentException("Sản phẩm " + detail.getSanPhamChiTiet().getMaAoChiTiet()
                                    + " không đủ tồn kho để tăng thêm " + (moi - cu) + " sản phẩm");
                        }
                    } else {
                        sanPhamChiTietRepository.hoanKho(idSpct, cu - moi);
                    }
                    logBuilder.append(String.format("SP %s: SL %d->%d; ",
                            detail.getSanPhamChiTiet().getMaAoChiTiet(), cu, moi));
                    detail.setSoLuong(moi);
                    hoaDonChiTietRepository.save(detail);
                }
            }
        }

        // Tính lại tienTruocGiam = SUM(soLuong * donGia)
        BigDecimal tienTruocGiamMoi = currentItems.stream()
                .map(c -> c.getDonGia().multiply(BigDecimal.valueOf(c.getSoLuong())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal tienTruocGiamCu = h.getTienTruocGiam();
        h.setTienTruocGiam(tienTruocGiamMoi);

        // Tính lại giảm giá theo voucher đang gắn (nếu còn đủ điều kiện tối thiểu)
        BigDecimal tienGiamMoi = BigDecimal.ZERO;
        if (h.getGiamGia() != null) {
            tienGiamMoi = giamGiaService.calculateDiscountAmount(h.getGiamGia(), tienTruocGiamMoi);
        }
        h.setTienGiamGia(tienGiamMoi);

        // Phí giao hàng: Nếu đơn >= 10 triệu thì miễn phí vận chuyển (Video [33:40])
        BigDecimal phiShipCu = h.getPhiGiaoHang();
        BigDecimal phiShipMoi = req.phiGiaoHang() != null ? req.phiGiaoHang() : h.getPhiGiaoHang();
        if (tienTruocGiamMoi.compareTo(FREE_SHIP_THRESHOLD) >= 0) {
            phiShipMoi = BigDecimal.ZERO;
        }
        if (phiShipCu.compareTo(phiShipMoi) != 0) {
            logBuilder.append(String.format("Phí ship: %s->%s; ", phiShipCu.toPlainString(), phiShipMoi.toPlainString()));
        }
        h.setPhiGiaoHang(phiShipMoi);

        // Bắt buộc theo CK_HoaDon_Tien: tong_tien = tien_truoc_giam - tien_giam_gia + phi_giao_hang
        BigDecimal tongTienMoi = tienTruocGiamMoi.subtract(tienGiamMoi).add(phiShipMoi);
        if (tienTruocGiamCu.compareTo(tienTruocGiamMoi) != 0) {
            logBuilder.append(String.format("Tổng tiền hàng: %s->%s; ", tienTruocGiamCu.toPlainString(), tienTruocGiamMoi.toPlainString()));
        }
        h.setTongTien(tongTienMoi);

        if (!logBuilder.isEmpty()) {
            appendLog(h, logBuilder.toString());
        }
        hoaDonRepository.save(h);
        return toResponse(h, currentItems);
    }

    // Hoàn kho nguyên tử cho toàn bộ dòng của đơn (thứ tự id tăng dần để tránh khóa chéo)
    private void hoanKhoTheoDon(List<HoaDonChiTiet> items) {
        items.stream()
                .sorted(java.util.Comparator.comparingInt(i -> i.getSanPhamChiTiet().getId()))
                .forEach(i -> sanPhamChiTietRepository.hoanKho(i.getSanPhamChiTiet().getId(), i.getSoLuong()));
    }

    private boolean isPosDraft(HoaDon h) {
        return "Tại quầy".equals(h.getHinhThucMuaHang())
                && CHO_XAC_NHAN.equals(h.getTrangThai())
                && "Chưa thanh toán".equals(h.getTrangThaiThanhToan())
                && h.getMaHoaDon() != null
                && h.getMaHoaDon().startsWith("POS");
    }

    // Ghi lịch sử ngắn gọn vào cột ghi_chu (tối đa 255 ký tự trong DB)
    private void appendLog(HoaDon h, String action) {
        String timeStr = LocalDateTime.now().format(LOG_TIME_FMT);
        String entry = "[" + timeStr + "] " + action;
        String current = h.getGhiChu() != null ? h.getGhiChu() : "";
        String combined = current.isEmpty() ? entry : current + " | " + entry;
        if (combined.length() > 250) {
            combined = combined.substring(combined.length() - 250);
        }
        h.setGhiChu(combined);
    }

    private HoaDonResponse toResponse(HoaDon h, List<HoaDonChiTiet> items) {
        KhachHang kh = h.getKhachHang();
        NhanVien nv = h.getNhanVien();
        GiamGia gg = h.getGiamGia();

        List<HoaDonChiTietResponse> itemDtos = items.stream().map(c -> {
            SanPhamChiTiet v = c.getSanPhamChiTiet();
            return new HoaDonChiTietResponse(
                    c.getId(),
                    v.getId(),
                    v.getMaAoChiTiet(),
                    v.getSanPham().getTenAo(),
                    v.getMauSac().getTenMau(),
                    v.getMauSac().getMaHex(),
                    v.getKichThuoc().getTenKichThuoc(),
                    v.getChatLieu() == null ? null : v.getChatLieu().getTenChatLieu(),
                    v.getAnhUrl(),
                    c.getSoLuong(),
                    v.getSoLuong(),
                    c.getDonGia(),
                    c.getDonGia().multiply(BigDecimal.valueOf(c.getSoLuong()))
            );
        }).toList();

        return new HoaDonResponse(
                h.getId(),
                h.getMaHoaDon(),
                kh != null ? kh.getId() : null,
                kh != null ? kh.getMaKhachHang() : null,
                kh != null ? kh.getHoVaTen() : "Khách lẻ",
                kh != null ? kh.getEmail() : null,
                nv != null ? nv.getId() : null,
                nv != null ? nv.getMaNhanVien() : null,
                nv != null ? nv.getHoVaTen() : null,
                gg != null ? gg.getId() : null,
                gg != null ? gg.getMaGiamGia() : null,
                gg != null ? gg.getTenGiamGia() : null,
                gg != null ? gg.getLoaiGiamGia() : null,
                gg != null ? gg.getGiaTriGiam() : null,
                h.getTenNguoiNhan(),
                h.getSdtNguoiNhan(),
                h.getDiaChiGiaoHang(),
                h.getPhuongThucThanhToan(),
                h.getPhuongThucThanhToanOnline(),
                h.getTrangThaiThanhToan(),
                h.getMaGiaoDich(),
                h.getTienTruocGiam(),
                h.getTienGiamGia(),
                h.getPhiGiaoHang(),
                h.getTongTien(),
                h.getHinhThucMuaHang(),
                h.getGhiChu(),
                h.getTrangThai(),
                h.getNgayTao(),
                itemDtos
        );
    }
}
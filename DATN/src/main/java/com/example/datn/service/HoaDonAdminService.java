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
    private final GiamGiaRepository giamGiaRepository;
    private final NhanVienRepository nhanVienRepository;
    private final TonKhoDonHangService tonKho;

    // 5 trạng thái chuẩn theo CK_HoaDon_TrangThai trong SQL Server
    public static final String CHO_XAC_NHAN = "Chờ xác nhận";
    public static final String DA_XAC_NHAN = "Đã xác nhận";
    public static final String DANG_GIAO_HANG = "Đang giao hàng";
    public static final String DA_HOAN_THANH = "Đã hoàn thành";
    public static final String DA_HUY = "Đã hủy";

    // Đây là thao tác khi đang giao, trạng thái lưu trong SQL vẫn là Đã hủy.
    private static final String GIAO_THAT_BAI = "Giao hàng thất bại";
    private static final String LY_DO_HUY = "Lý do hủy đơn: ";
    private static final String LY_DO_GIAO = "Lý do giao hàng thất bại: ";
    private static final int MAX_LY_DO = 180;

    private static final Set<String> VALID_STATUSES = Set.of(
            CHO_XAC_NHAN, DA_XAC_NHAN, DANG_GIAO_HANG, DA_HOAN_THANH, DA_HUY
    );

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
        List<HoaDon> visible = orders.stream().filter(this::shouldShowInAdminInvoiceList).toList();
        var byOrder = new java.util.HashMap<Integer, List<HoaDonChiTiet>>();
        // Chia lô để tránh vượt giới hạn tham số của SQL Server.
        for (int i = 0; i < visible.size(); i += 500) {
            var ids = visible.subList(i, Math.min(i + 500, visible.size())).stream().map(HoaDon::getId).toList();
            for (var line : hoaDonChiTietRepository.findByOrderIds(ids)) {
                byOrder.computeIfAbsent(line.getHoaDon().getId(), key -> new java.util.ArrayList<>()).add(line);
            }
        }
        return visible.stream()
                .map(h -> toResponse(h, byOrder.getOrDefault(h.getId(), List.of())))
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

    // Khóa hóa đơn trước khi xác nhận, hủy hoặc chuyển giao.
    @Transactional
    public HoaDonResponse updateStatus(Integer id, CapNhatTrangThaiHoaDonRequest req) {
        boolean giaoThatBai = GIAO_THAT_BAI.equals(req.trangThaiMoi());
        String moi = giaoThatBai ? DA_HUY : req.trangThaiMoi();
        if (moi == null || !VALID_STATUSES.contains(moi)) {
            throw new RuntimeException("Trạng thái không hợp lệ với CSDL: " + moi);
        }

        HoaDon h = hoaDonRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy hóa đơn ID: " + id));
        String cu = h.getTrangThai();
        boolean posDraft = isPosDraft(h);

        String lyDo = req.lyDoGhiChu() == null ? "" : req.lyDoGhiChu()
                                                      .replaceAll("(?U)\\s+", " ").strip();
        if (DA_HUY.equals(moi)) {
            if (lyDo.isBlank() || lyDo.length() > MAX_LY_DO) {
                throw new IllegalArgumentException("Vui lòng nhập lý do " + (giaoThatBai ? "giao hàng thất bại" : "hủy đơn")
                        + " (tối đa " + MAX_LY_DO + " ký tự)");
            }
            if (DA_HUY.equals(cu)) return getDetail(id); // Gửi lại không hoàn kho lần hai.
            if (giaoThatBai && !DANG_GIAO_HANG.equals(cu)) {
                throw new IllegalArgumentException("Chỉ được báo giao thất bại khi đơn đang giao hàng");
            }
            if (!giaoThatBai && !CHO_XAC_NHAN.equals(cu)) {
                throw new IllegalArgumentException("Chỉ được hủy đơn đang chờ xác nhận");
            }
        }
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

        boolean vnPay = ThanhToanService.VNPAY.equals(h.getPhuongThucThanhToan());
        if (DA_HUY.equals(moi)) {
            tonKho.hoanNeuDaTru(h);
            if (!posDraft && h.getGiamGia() != null) {
                giamGiaRepository.hoanLuot(h.getGiamGia().getId());
            }
            if (vnPay && ThanhToanService.DA_THANH_TOAN.equals(h.getTrangThaiThanhToan())) {
                h.setTrangThaiThanhToan(ThanhToanService.CAN_HOAN_TIEN);
            }
        } else if (!posDraft && "Online".equalsIgnoreCase(h.getHinhThucMuaHang())) {
            if (vnPay && (!ThanhToanService.DA_THANH_TOAN.equals(h.getTrangThaiThanhToan())
                    || !tonKho.daTruKho(h))) {
                throw new IllegalArgumentException("Đơn VNPay chưa thanh toán thành công hoặc chưa trừ kho");
            }
            boolean xacNhan = CHO_XAC_NHAN.equals(cu) && DA_XAC_NHAN.equals(moi);
            if (!xacNhan && !(DA_XAC_NHAN.equals(cu) && DANG_GIAO_HANG.equals(moi))
                    && !(DANG_GIAO_HANG.equals(cu) && DA_HOAN_THANH.equals(moi))) {
                throw new IllegalArgumentException("Không thể chuyển từ " + cu + " sang " + moi);
            }
            if (xacNhan && !vnPay) {
                var loi = tonKho.thuTruKho(h);
                if (loi.isPresent()) throw new IllegalArgumentException(loi.get());
            }
        }

        // Thu tiền COD khi giao thành công.
        if (DA_HOAN_THANH.equals(moi) && "Chưa thanh toán".equals(h.getTrangThaiThanhToan())) {
            h.setTrangThaiThanhToan("Đã thanh toán");
        }

        if (req.idNhanVien() != null && h.getNhanVien() == null) {
            nhanVienRepository.findById(req.idNhanVien()).ifPresent(h::setNhanVien);
        }

        h.setTrangThai(moi);
        if (DA_HUY.equals(moi)) {
            appendLog(h, (giaoThatBai ? LY_DO_GIAO : LY_DO_HUY) + lyDo);
        } else {
            appendLog(h, "Đổi TT: " + cu + " -> " + moi + (lyDo.isEmpty() ? "" : " (" + lyDo + ")"));
        }
        hoaDonRepository.save(h);

        return getDetail(id);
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
        String combined = current.isEmpty() ? entry : current + "\n" + entry;
        if (combined.length() > 250) {
            combined = combined.substring(combined.length() - 250);
        }
        h.setGhiChu(combined);
    }

    // Ghi nhận loại thao tác theo đầu dòng do máy chủ tạo, không dò từ khóa trong lý do.
    static boolean laDonHoanTra(HoaDon h) {
        if (!DA_HUY.equals(h.getTrangThai()) || h.getGhiChu() == null) return false;
        String note = h.getGhiChu();
        String last = note.substring(note.lastIndexOf('\n') + 1);
        if (last.startsWith(DonHangKhachService.GHI_CHU_HUY)) return false;
        int stamp = last.indexOf("] ");
        if (stamp >= 0) {
            String action = last.substring(stamp + 2);
            if (action.startsWith(LY_DO_HUY)) return false;
            if (action.startsWith(LY_DO_GIAO)) return true;
        }
        // Tương thích hóa đơn cũ được lưu trước khi bổ sung lý do.
        String history = note.toLowerCase(java.util.Locale.ROOT);
        return history.contains("giao hàng thất bại") || history.contains("giao thất bại");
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
                tonKho.daTruKho(h),
                laDonHoanTra(h),
                itemDtos
        );
    }
}
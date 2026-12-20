package com.example.datn.service;

import com.example.datn.dto.DonHangChiTietResponse;
import com.example.datn.dto.DonHangTomTat;
import com.example.datn.dto.PageResponse;
import com.example.datn.entity.Anh;
import com.example.datn.entity.HoaDon;
import com.example.datn.entity.HoaDonChiTiet;
import com.example.datn.entity.SanPhamChiTiet;
import com.example.datn.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DonHangKhachService {
    private static final String CHO_XAC_NHAN = "Chờ xác nhận";
    private static final String DA_HUY = "Đã hủy";
    private static final String DA_THANH_TOAN = "Đã thanh toán";
    private static final String DA_HOAN_TIEN = "Đã hoàn tiền";
    static final String GHI_CHU_HUY = "Khách hủy đơn. Lý do: ";
    private static final List<String> LY_DO_HUY = List.of(
            "Tôi đặt nhầm sản phẩm, màu sắc hoặc kích cỡ",
            "Tôi muốn thay đổi địa chỉ hoặc số điện thoại nhận hàng",
            "Tôi muốn thay đổi phương thức thanh toán",
            "Tôi đã đặt trùng đơn",
            "Tôi không còn nhu cầu mua hàng"
    );
    private static final String GHI_CHU_QUA_HAN = "Quá hạn thanh toán QR";

    private final HoaDonRepository hdRepo;
    private final HoaDonChiTietRepository ctRepo;
    private final TonKhoDonHangService tonKho;
    private final GiamGiaRepository ggRepo;
    private final AnhRepository anhRepo;

    // PageResponse.tongSanPham ở đây là tổng số đơn hàng
    @Transactional(readOnly = true)
    public PageResponse<DonHangTomTat> danhSach(Integer idKh, String trangThai, int trang, int kichThuoc) {
        int size = Math.min(Math.max(kichThuoc, 1), 20);
        int page = Math.max(trang, 1);
        Pageable pageable = PageRequest.of(page - 1, size, Sort.by(Sort.Direction.DESC, "id"));

        Page<HoaDon> result = (trangThai == null || trangThai.isBlank())
                ? hdRepo.findByKhachHang_Id(idKh, pageable)
                : hdRepo.findByKhachHang_IdAndTrangThai(idKh, trangThai, pageable);

        List<Integer> ids = result.getContent().stream().map(HoaDon::getId).toList();
        Map<Integer, List<HoaDonChiTiet>> lines = ids.isEmpty() ? Map.of()
                : ctRepo.findByOrderIds(ids).stream().collect(Collectors.groupingBy(c -> c.getHoaDon().getId()));
        Map<Integer, List<Anh>> images = anhOf(lines.values().stream().flatMap(List::stream).toList());

        List<DonHangTomTat> items = result.getContent().stream()
                .map(h -> tomTat(h, lines.getOrDefault(h.getId(), List.of()), images)).toList();
        return new PageResponse<>(items, page, size, result.getTotalElements(), Math.max(1, result.getTotalPages()));
    }

    @Transactional(readOnly = true)
    public DonHangChiTietResponse chiTiet(Integer idKh, String ma) {
        HoaDon h = timDon(idKh, ma);
        List<HoaDonChiTiet> lines = ctRepo.findByOrderIds(List.of(h.getId()));
        Map<Integer, List<Anh>> images = anhOf(lines);

        List<DonHangChiTietResponse.Dong> dong = lines.stream().map(c -> {
            SanPhamChiTiet v = c.getSanPhamChiTiet();
            BigDecimal gia = c.getDonGia() == null ? BigDecimal.ZERO : c.getDonGia();
            return new DonHangChiTietResponse.Dong(
                    v.getSanPham().getId(), v.getSanPham().getTenAo(), v.getMaAoChiTiet(),
                    v.getMauSac().getMaMau(), v.getMauSac().getTenMau(),
                    v.getMauSac().getMaHex() != null ? v.getMauSac().getMaHex() : "#cccccc",
                    v.getKichThuoc().getTenKichThuoc(),
                    c.getSoLuong(), gia, gia.multiply(BigDecimal.valueOf(c.getSoLuong())),
                    pickImage(images.getOrDefault(v.getSanPham().getId(), List.of()), v.getMauSac().getId()));
        }).toList();

        return new DonHangChiTietResponse(
                h.getMaHoaDon(), h.getNgayTao(), h.getTrangThai(), h.getTrangThaiThanhToan(),
                h.getPhuongThucThanhToan(), h.getTenNguoiNhan(), h.getSdtNguoiNhan(), h.getDiaChiGiaoHang(),
                h.getGhiChu(), h.getTienTruocGiam(), h.getTienGiamGia(), h.getPhiGiaoHang(), h.getTongTien(),
                h.getGiamGia() == null ? null : h.getGiamGia().getMaGiamGia(),
                CHO_XAC_NHAN.equals(h.getTrangThai()),
                CHO_XAC_NHAN.equals(h.getTrangThai()) ? LY_DO_HUY : List.of(), dong);
    }

    @Transactional
    public void huy(Integer idKh, String ma, String lyDo, String lyDoKhac) {
        String noiDung;
        if ("Khác".equals(lyDo)) {
            noiDung = lyDoKhac == null ? "" : lyDoKhac.replaceAll("(?U)\\s+", " ").strip();
            if (noiDung.isBlank() || noiDung.length() > 180) {
                throw new IllegalArgumentException("Vui lòng nhập lý do hủy đơn (tối đa 180 ký tự)");
            }
        } else {
            if (lyDo == null || !LY_DO_HUY.contains(lyDo)) {
                throw new IllegalArgumentException("Vui lòng chọn lý do hủy đơn");
            }
            noiDung = lyDo;
        }
        HoaDon h = hdRepo.findByMaAndKhachForUpdate(ma, idKh)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy đơn hàng"));
        huyDon(h, GHI_CHU_HUY + noiDung);
    }

    // Tự động hủy đơn QR chưa thanh toán sau thời hạn. Trả về false nếu đơn đã được xử lý trước đó.
    @Transactional
    public boolean huyQuaHan(Integer idDon, LocalDateTime han) {
        HoaDon h = hdRepo.findByIdForUpdate(idDon).orElse(null);
        // Kiểm tra lại sau khi đã khóa: webhook có thể vừa xác nhận thanh toán.
        if (h == null || !ThanhToanService.QR.equals(h.getPhuongThucThanhToan())
                || !ThanhToanService.CHO_THANH_TOAN.equals(h.getTrangThaiThanhToan())
                || !CHO_XAC_NHAN.equals(h.getTrangThai())
                || h.getNgayTao() == null || h.getNgayTao().isAfter(han)) return false;
        // Không nuốt lỗi: hủy đơn, hoàn kho và voucher phải rollback cùng nhau nếu thất bại.
        huyDon(h, GHI_CHU_QUA_HAN);
        return true;
    }

    // Xóa đơn VNPay quá hạn. Chỉ đơn tạo bằng bản cũ mới có hàng đã giữ.
    @Transactional
    public boolean xoaQuaHanVnPay(Integer idDon, LocalDateTime han) {
        HoaDon h = hdRepo.findByIdForUpdate(idDon).orElse(null);
        // Kiểm tra lại sau khi đã khóa dòng: IPN/trang kết quả của VNPay có thể vừa ghi nhận thanh toán.
        if (h == null || !ThanhToanService.VNPAY.equals(h.getPhuongThucThanhToan())
                || !ThanhToanService.CHO_THANH_TOAN.equals(h.getTrangThaiThanhToan())
                || !CHO_XAC_NHAN.equals(h.getTrangThai())
                || h.getNgayTao() == null || h.getNgayTao().isAfter(han)) return false;

        // Đọc hết dữ liệu cần dùng TRƯỚC khi chạy các lệnh xóa/cập nhật (chúng làm sạch bộ nhớ đệm Hibernate)
        Integer idMa = h.getGiamGia() == null ? null : h.getGiamGia().getId();
        tonKho.hoanNeuDaTru(h);
        ctRepo.xoaTheoHoaDon(idDon);
        if (hdRepo.xoaNeuChoThanhToan(idDon, ThanhToanService.CHO_THANH_TOAN) == 0) {
            // Ném lỗi để rollback cả việc xóa chi tiết ở trên
            throw new IllegalStateException("Đơn " + idDon + " không còn ở trạng thái chờ thanh toán");
        }
        if (idMa != null) ggRepo.hoanLuot(idMa);
        return true;
    }

    private void huyDon(HoaDon h, String lyDo) {
        if (!CHO_XAC_NHAN.equals(h.getTrangThai())) {
            throw new RuntimeException("Không thể hủy đơn đang ở trạng thái " + h.getTrangThai());
        }
        tonKho.hoanNeuDaTru(h);
        if (h.getGiamGia() != null) ggRepo.hoanLuot(h.getGiamGia().getId());
        h.setTrangThai(DA_HUY);
        h.setGhiChu(noiGhiChu(h.getGhiChu(), lyDo));
        if (DA_THANH_TOAN.equals(h.getTrangThaiThanhToan())) {
            h.setTrangThaiThanhToan(ThanhToanService.VNPAY.equals(h.getPhuongThucThanhToan())
                    ? ThanhToanService.CAN_HOAN_TIEN : DA_HOAN_TIEN);
        }
    }

    // ---------------------------------------------------------------

    private HoaDon timDon(Integer idKh, String ma) {
        return hdRepo.findByMaHoaDonAndKhachHang_Id(ma, idKh)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy đơn hàng"));
    }

    private DonHangTomTat tomTat(HoaDon h, List<HoaDonChiTiet> lines, Map<Integer, List<Anh>> images) {
        int soSanPham = lines.stream().mapToInt(HoaDonChiTiet::getSoLuong).sum();
        String ten = null, hex = null, anh = null;
        if (!lines.isEmpty()) {
            SanPhamChiTiet v = lines.get(0).getSanPhamChiTiet();
            ten = v.getSanPham().getTenAo();
            hex = v.getMauSac().getMaHex() != null ? v.getMauSac().getMaHex() : "#cccccc";
            anh = pickImage(images.getOrDefault(v.getSanPham().getId(), List.of()), v.getMauSac().getId());
        }
        return new DonHangTomTat(h.getMaHoaDon(), h.getNgayTao(), h.getTrangThai(), h.getTrangThaiThanhToan(),
                h.getTongTien(), soSanPham, lines.size(), ten, hex, anh,
                lines.stream().map(DonHangTomTat.Dong::from).toList());
    }

    private Map<Integer, List<Anh>> anhOf(List<HoaDonChiTiet> lines) {
        Set<Integer> productIds = lines.stream()
                .map(c -> c.getSanPhamChiTiet().getSanPham().getId()).collect(Collectors.toSet());
        return productIds.isEmpty() ? Map.of()
                : anhRepo.findByProductIds(productIds).stream()
                  .collect(Collectors.groupingBy(a -> a.getSanPham().getId()));
    }

    private String pickImage(List<Anh> list, Integer idMau) {
        return list.stream().filter(a -> a.getMauSac() != null && idMau.equals(a.getMauSac().getId()))
                .findFirst()
                .or(() -> list.stream().filter(a -> a.getMauSac() == null).findFirst())
                .map(Anh::getAnhUrl).orElse(null);
    }

    // Ghi chú tối đa 255 ký tự: cắt phần ghi chú cũ, giữ nguyên dòng "Khách hủy đơn"
    private String noiGhiChu(String cu, String lyDo) {
        if (cu == null || cu.isBlank()) return lyDo;
        int keep = Math.min(cu.length(), 255 - lyDo.length() - 1);
        if (keep > 0 && Character.isHighSurrogate(cu.charAt(keep - 1))) keep--;
        return cu.substring(0, keep) + "\n" + lyDo;
    }
}
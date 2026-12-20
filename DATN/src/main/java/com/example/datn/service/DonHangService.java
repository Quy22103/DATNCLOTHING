package com.example.datn.service;

import com.example.datn.dto.*;
import com.example.datn.entity.*;
import com.example.datn.repository.*;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import com.example.datn.config.PaymentConfig;
import com.example.datn.config.VnPayConfig;

@Service
@RequiredArgsConstructor
public class DonHangService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String COD = "Thanh toán khi nhận hàng";

    private final SanPhamChiTietRepository ctRepo;
    private final GiamGiaRepository ggRepo;
    private final HoaDonRepository hdRepo;
    private final HoaDonChiTietRepository hdctRepo;
    private final KhachHangRepository khRepo;
    private final DiaChiRepository diaChiRepo;
    private final GioHangChiTietRepository ghRepo;
    private final PaymentConfig paymentCfg;
    private final VnPayConfig vnPayCfg;
    private final ShippingService shippingService;



    // gia = đơn giá thực tế khách phải trả (đã trừ đợt giảm giá nếu có)
    private record Dong(SanPhamChiTiet v, int soLuong, BigDecimal gia) {}
    private record Tinh(List<Dong> dong, BigDecimal truoc, BigDecimal giam, BigDecimal ship,
                        BigDecimal tong, GiamGia giamGia, Double km, boolean shipTamTinh) {}

    @Transactional(readOnly = true)
    public BaoGiaResponse baoGia(BaoGiaRequest r) {
        Tinh t = tinh(r.items(), r.maGiamGia(), r.duong(), r.xaPhuong(), r.quanHuyen(), r.tinhThanhPho());
        return new BaoGiaResponse(t.truoc(), t.giam(), t.ship(), t.tong(),
                t.giamGia() == null ? null : t.giamGia().getMaGiamGia(), t.km(), t.shipTamTinh());
    }

    @Transactional
    public DatHangResponse dat(Integer idKhach, DatHangRequest r) {
        boolean qr = "QR".equals(r.phuongThuc());
        boolean vnpay = "VNPAY".equals(r.phuongThuc());
        if (qr && !paymentCfg.daCauHinh()) {
            throw new RuntimeException("Cửa hàng chưa bật thanh toán QR, vui lòng chọn thanh toán khi nhận hàng");
        }
        if (vnpay && !vnPayCfg.daCauHinh()) {
            throw new RuntimeException("Cửa hàng chưa bật thanh toán VNPay, vui lòng chọn phương thức khác");
        }

        KhachHang kh = khRepo.findById(idKhach)
                .filter(k -> Boolean.TRUE.equals(k.getTrangThai()))
                .orElseThrow(() -> new RuntimeException("Tài khoản không hợp lệ"));

        Tinh t = tinh(r.items(), r.maGiamGia(), r.duong(), r.xaPhuong(), r.quanHuyen(), r.tinhThanhPho());

        // Tính lại tại server trước khi dùng voucher hoặc tạo đơn. Hỗ trợ client cũ chưa gửi tổng tiền.
        if (r.tongTienXacNhan() != null && t.tong().compareTo(r.tongTienXacNhan()) != 0) {
            throw new IllegalArgumentException("Tổng tiền đã thay đổi. Vui lòng kiểm tra và xác nhận lại đơn hàng.");
        }

        // COD và VNPay chỉ kiểm tra tồn ở bước đặt, chưa giữ hàng.
        // Giữ nguyên cách xử lý VietQR cũ nếu kênh này được bật lại.
        if (qr) {
            for (Dong d : t.dong()) {
                if (ctRepo.tryDeduct(d.v().getId(), d.soLuong()) != 1) {
                    throw new RuntimeException(ten(d.v()) + " vừa hết hàng, vui lòng kiểm tra lại giỏ hàng");
                }
            }
        }
        if (t.giamGia() != null && ggRepo.tryUse(t.giamGia().getId()) == 0) {
            throw new RuntimeException("Mã giảm giá vừa hết lượt sử dụng");
        }

        HoaDon hd = new HoaDon();
        hd.setMaHoaDon(newCode(qr));
        hd.setKhachHang(kh);
        hd.setGiamGia(t.giamGia());
        hd.setTenNguoiNhan(r.tenNguoiNhan().trim());
        hd.setSdtNguoiNhan(r.sdtNguoiNhan().replaceAll("\\s+", ""));
        hd.setDiaChiGiaoHang(Stream.of(r.duong(), r.xaPhuong(), r.quanHuyen(), r.tinhThanhPho())
                .filter(x -> x != null && !x.isBlank()).map(String::trim).collect(Collectors.joining(", ")));
        hd.setPhuongThucThanhToan(qr ? ThanhToanService.QR : vnpay ? ThanhToanService.VNPAY : COD);
        hd.setPhuongThucThanhToanOnline(qr ? "VietQR" : vnpay ? "VNPay" : null);
        hd.setTrangThaiThanhToan(qr || vnpay ? ThanhToanService.CHO_THANH_TOAN : "Chưa thanh toán");
        hd.setTienTruocGiam(t.truoc());
        hd.setTienGiamGia(t.giam());
        hd.setPhiGiaoHang(t.ship());
        hd.setTongTien(t.tong());
        hd.setHinhThucMuaHang("Online");
        hd.setGhiChu(r.ghiChu() == null || r.ghiChu().isBlank() ? null : r.ghiChu().trim());
        hd.setTrangThai("Chờ xác nhận");
        hdRepo.save(hd);

        List<HoaDonChiTiet> chiTiet = new ArrayList<>();
        for (Dong d : t.dong()) {
            HoaDonChiTiet ct = new HoaDonChiTiet();
            ct.setHoaDon(hd);
            ct.setSanPhamChiTiet(d.v());
            ct.setSoLuong(d.soLuong());
            ct.setDonGia(d.gia().setScale(2, RoundingMode.HALF_UP));   // giá thực trả tại thời điểm mua (đã trừ khuyến mãi)
            chiTiet.add(ct);
        }
        hdctRepo.saveAll(chiTiet);

        if (Boolean.TRUE.equals(r.luuDiaChi())) saveAddress(idKhach, r);
        ghRepo.deleteByKhachHang(idKhach);            // đặt xong thì xóa giỏ hàng trên server

        return new DatHangResponse(hd.getMaHoaDon(), t.tong(), t.giam(), t.ship());
    }

    // ---------------------------------------------------------------

    private Tinh tinh(List<CartItemRequest> items, String maGiamGia,
                      String duong, String xaPhuong, String quanHuyen, String tinhThanhPho) {
        if (items == null || items.isEmpty()) throw new RuntimeException("Giỏ hàng trống");

        Map<Integer, Integer> qty = new TreeMap<>();        // TreeMap = đã sắp theo mã
        for (CartItemRequest i : items) qty.merge(i.idBienThe(), i.soLuong(), Integer::sum);

        Map<Integer, SanPhamChiTiet> byId = ctRepo.findAllByIdWithDetails(qty.keySet()).stream()
                .collect(Collectors.toMap(SanPhamChiTiet::getId, v -> v));

        LocalDate homNay = LocalDate.now();      // dùng chung 1 mốc ngày cho cả đơn
        List<Dong> dong = new ArrayList<>();
        BigDecimal truoc = BigDecimal.ZERO;
        for (Map.Entry<Integer, Integer> e : qty.entrySet()) {
            SanPhamChiTiet v = byId.get(e.getKey());
            if (v == null || !Boolean.TRUE.equals(v.getTrangThai()) || !Boolean.TRUE.equals(v.getSanPham().getTrangThai())) {
                throw new RuntimeException("Có sản phẩm trong giỏ hàng không còn được bán, vui lòng xóa khỏi giỏ");
            }
            if (e.getValue() > 99) throw new RuntimeException("Mỗi sản phẩm tối đa 99 cái");
            int ton = v.getSoLuong() == null ? 0 : v.getSoLuong();
            if (e.getValue() > ton) {
                throw new RuntimeException(ten(v) + (ton == 0 ? " đã hết hàng" : " chỉ còn " + ton + " sản phẩm"));
            }
            BigDecimal gia = GiaKhuyenMaiService.giaSauKhuyenMai(v, homNay);
            dong.add(new Dong(v, e.getValue(), gia));
            truoc = truoc.add(gia.multiply(BigDecimal.valueOf(e.getValue())));
        }

        GiamGia gg = null;
        BigDecimal giam = BigDecimal.ZERO;
        if (maGiamGia != null && !maGiamGia.isBlank()) {
            gg = ggRepo.findByMaGiamGiaIgnoreCase(maGiamGia.trim())
                    .orElseThrow(() -> new RuntimeException("Mã giảm giá không hợp lệ"));
            kiemTraMa(gg, truoc);
            giam = tinhGiam(gg, truoc);
        }

        // Phí ship tính ở server theo khoảng cách từ cửa hàng (miễn phí nếu đủ điều kiện)
        ShippingService.PhiShip ps = shippingService.tinhPhi(truoc, duong, xaPhuong, quanHuyen, tinhThanhPho);
        BigDecimal ship = ps.phi();
        BigDecimal tong = truoc.subtract(giam).add(ship);
        return new Tinh(dong, s2(truoc), s2(giam), s2(ship), s2(tong), gg, ps.km(), ps.tamTinh());
    }

    private void kiemTraMa(GiamGia g, BigDecimal truoc) {
        LocalDate today = LocalDate.now();
        if (!Boolean.TRUE.equals(g.getTrangThai())) throw new RuntimeException("Mã giảm giá không hợp lệ");
        if (today.isBefore(g.getNgayBatDau())) throw new RuntimeException("Mã giảm giá chưa đến thời gian áp dụng");
        if (today.isAfter(g.getNgayKetThuc())) throw new RuntimeException("Mã giảm giá đã hết hạn");
        if (g.getSoLuongDaDung() >= g.getSoLuong()) throw new RuntimeException("Mã giảm giá đã hết lượt sử dụng");
        if (truoc.compareTo(g.getGiaTriToiThieu()) < 0) {
            throw new RuntimeException("Đơn hàng cần tối thiểu "
                    + String.format("%,.0f", g.getGiaTriToiThieu()).replace(',', '.') + " ₫ để dùng mã này");
        }
    }

    private BigDecimal tinhGiam(GiamGia g, BigDecimal truoc) {
        BigDecimal giam = "PHAN_TRAM".equals(g.getLoaiGiamGia())
                ? truoc.multiply(g.getGiaTriGiam()).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP)
                : g.getGiaTriGiam();
        if (g.getToiDaGiamGia() != null && giam.compareTo(g.getToiDaGiamGia()) > 0) giam = g.getToiDaGiamGia();
        if (giam.compareTo(truoc) > 0) giam = truoc;
        return giam;
    }

    private void saveAddress(Integer idKhach, DatHangRequest r) {
        String quan = r.quanHuyen() == null ? "" : r.quanHuyen().trim();     // cột quan_huyen không cho NULL
        List<DiaChi> saved = diaChiRepo.findByIdKhachHangOrderByMacDinhDescIdAsc(idKhach);
        boolean dup = saved.stream().anyMatch(d ->
                eq(d.getTinhThanhPho(), r.tinhThanhPho()) && eq(d.getQuanHuyen(), quan)
                        && eq(d.getXaPhuong(), r.xaPhuong()) && eq(d.getDuong(), r.duong()));
        if (dup) return;
        DiaChi d = new DiaChi();
        d.setIdKhachHang(idKhach);
        d.setTinhThanhPho(r.tinhThanhPho().trim());
        d.setQuanHuyen(quan);
        d.setXaPhuong(r.xaPhuong().trim());
        d.setDuong(r.duong().trim());
        d.setMacDinh(saved.isEmpty());               // địa chỉ đầu tiên làm mặc định
        diaChiRepo.save(d);
    }

    private boolean eq(String a, String b) {
        String x = a == null ? "" : a.trim(), y = b == null ? "" : b.trim();
        return x.equalsIgnoreCase(y);
    }

    private String newCode(boolean vietQr) {
        // COD/VNPay dùng năm 4 chữ số để phân biệt đơn cũ đã giữ hàng ngay lúc đặt.
        // Giữ nguyên định dạng 12 chữ số của kênh VietQR để đối chiếu nội dung chuyển khoản.
        String day = LocalDate.now().format(vietQr
                ? DateTimeFormatter.ofPattern("yyMMdd") : DateTimeFormatter.BASIC_ISO_DATE);
        for (int i = 0; i < 5; i++) {
            String code = "HD" + day + String.format("%06d", RANDOM.nextInt(1_000_000));
            if (!hdRepo.existsByMaHoaDon(code)) return code;
        }
        throw new RuntimeException("Không tạo được mã đơn hàng, vui lòng thử lại");
    }

    private String ten(SanPhamChiTiet v) {
        return v.getSanPham().getTenAo() + " (" + v.getMauSac().getTenMau() + ", "
                + v.getKichThuoc().getTenKichThuoc() + ")";
    }

    private BigDecimal s2(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
package com.example.datn.service;

import com.example.datn.entity.HoaDon;
import com.example.datn.entity.SanPhamChiTiet;
import com.example.datn.repository.HoaDonChiTietRepository;
import com.example.datn.repository.SanPhamChiTietRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class TonKhoDonHangService {
    private final HoaDonChiTietRepository chiTiet;
    private final SanPhamChiTietRepository kho;
    private final JdbcTemplate jdbc;

    // Trạng thái đơn và thanh toán được ghi trong cùng giao dịch với số lượng tồn.
    public boolean daTruKho(HoaDon don) {
        if ("Đã hủy".equals(don.getTrangThai())) return false;
        if ("Tại quầy".equals(don.getHinhThucMuaHang())
                || ThanhToanService.QR.equals(don.getPhuongThucThanhToan())) return true;
        if (ThanhToanService.DA_THANH_TOAN.equals(don.getTrangThaiThanhToan())) return true;
        if ("Chờ xác nhận".equals(don.getTrangThai())) {
            // Chỉ đơn chờ chưa trả tiền có mã theo định dạng cũ mới cần đối chiếu.
            return don.getMaHoaDon() != null && don.getMaHoaDon().matches("HD[0-9]{12}")
                    && donCuDaGiuHang(don.getId());
        }
        return "Đã xác nhận".equals(don.getTrangThai())
                || "Đang giao hàng".equals(don.getTrangThai())
                || "Đã hoàn thành".equals(don.getTrangThai());
    }

    // Bản gốc luôn trừ khi tạo đơn. Bản trung gian lưu cờ riêng. Không đưa cờ vào
    // ánh xạ JPA hay câu SQL vì bảng gốc không có cột này. Chỉ đọc với đơn cũ.
    private boolean donCuDaGiuHang(Integer id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select * from Hoa_don where id = ?", (rs, row) -> {
            var meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                if ("da_tru_kho".equalsIgnoreCase(meta.getColumnName(i))) return rs.getBoolean(i);
            }
            return true;
        }, id));
    }

    // Bên gọi phải khóa hóa đơn trước. Khóa sản phẩm theo ID tăng dần và kiểm tra
    // toàn bộ rồi mới ghi, để VNPay có thể ghi nhận tiền về dù thiếu một mặt hàng.
    public Optional<String> thuTruKho(HoaDon don) {
        if (daTruKho(don)) return Optional.empty();
        var nhuCau = chiTiet.nhuCauKho(don.getId());
        if (nhuCau.isEmpty()) return Optional.of("Đơn hàng không có sản phẩm");
        var canTru = new LinkedHashMap<SanPhamChiTiet, Integer>();
        for (var dong : nhuCau) {
            int sl = Math.toIntExact(dong.getSoLuong());
            if (sl <= 0) throw new IllegalStateException("Số lượng đặt không hợp lệ");
            var sp = kho.findByIdForUpdate(dong.getIdSpct()).orElseThrow();
            if (!Boolean.TRUE.equals(sp.getTrangThai()) || !Boolean.TRUE.equals(sp.getSanPham().getTrangThai())) {
                return Optional.of("Sản phẩm " + sp.getMaAoChiTiet() + " đã ngừng bán");
            }
            if (sp.getSoLuong() < sl) {
                return Optional.of("Không đủ tồn kho cho " + sp.getMaAoChiTiet()
                        + " (cần " + sl + ", còn " + sp.getSoLuong() + ")");
            }
            canTru.put(sp, sl);
        }
        canTru.forEach((sp, sl) -> sp.setSoLuong(sp.getSoLuong() - sl));
        return Optional.empty();
    }

    public void hoanNeuDaTru(HoaDon don) {
        if (!daTruKho(don)) return;
        for (var dong : chiTiet.nhuCauKho(don.getId())) {
            int sl = Math.toIntExact(dong.getSoLuong());
            if (sl <= 0 || kho.hoanKho(dong.getIdSpct(), sl) != 1) {
                throw new IllegalStateException("Không thể hoàn kho cho đơn " + don.getMaHoaDon());
            }
        }
    }
}

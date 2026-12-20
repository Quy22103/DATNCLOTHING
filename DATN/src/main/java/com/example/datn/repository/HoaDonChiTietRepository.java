package com.example.datn.repository;

import com.example.datn.entity.HoaDonChiTiet;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface HoaDonChiTietRepository extends JpaRepository<HoaDonChiTiet, Integer> {

    @Query("""
        select c from HoaDonChiTiet c
          join fetch c.hoaDon
          join fetch c.sanPhamChiTiet v
          join fetch v.sanPham
          join fetch v.mauSac
          join fetch v.kichThuoc
          left join fetch v.chatLieu
        where c.hoaDon.id in :ids
        order by c.id
        """)
    List<HoaDonChiTiet> findByOrderIds(@Param("ids") Collection<Integer> ids);

    // Chỉ lấy mã và số lượng trước khi khóa bản ghi sản phẩm, tránh đọc tồn cũ vào persistence context.
    interface NhuCauKho {
        Integer getIdSpct();
        Long getSoLuong();
    }

    @Query("""
        select c.sanPhamChiTiet.id as idSpct, sum(c.soLuong) as soLuong
        from HoaDonChiTiet c where c.hoaDon.id = :id
        group by c.sanPhamChiTiet.id order by c.sanPhamChiTiet.id
        """)
    List<NhuCauKho> nhuCauKho(@Param("id") Integer id);

    // Xóa toàn bộ dòng chi tiết của một hóa đơn (dùng khi xóa đơn VNPay quá hạn)
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from HoaDonChiTiet c where c.hoaDon.id = :id")
    int xoaTheoHoaDon(@Param("id") Integer id);

    // Không tính phiếu POS tạm, đơn đã hủy hay đơn chờ xác nhận chưa trả tiền.
    @Query("""
        select v.sanPham.id, sum(c.soLuong)
        from HoaDonChiTiet c
          join c.sanPhamChiTiet v
          join c.hoaDon h
        where h.trangThai <> :huy
          and (h.trangThai <> 'Chờ xác nhận' or h.trangThaiThanhToan = 'Đã thanh toán')
          and not (h.hinhThucMuaHang = 'Tại quầy'
                   and h.trangThai = 'Chờ xác nhận'
                   and h.trangThaiThanhToan = 'Chưa thanh toán'
                   and h.maHoaDon like 'POS%')
        group by v.sanPham.id
        """)
    List<Object[]> daBanTheoSanPham(@Param("huy") String huy);
}
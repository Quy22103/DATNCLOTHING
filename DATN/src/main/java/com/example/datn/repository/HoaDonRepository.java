package com.example.datn.repository;

import jakarta.persistence.LockModeType;
import com.example.datn.entity.HoaDon;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface HoaDonRepository extends JpaRepository<HoaDon, Integer> {

    // =====================================================
    // 1. KIỂM TRA VÀ TÌM KIẾM HÓA ĐƠN
    // =====================================================

    // Kiểm tra mã hóa đơn đã tồn tại
    boolean existsByMaHoaDon(String maHoaDon);

    // Kiểm tra mã giao dịch đã tồn tại
    boolean existsByMaGiaoDich(String maGiaoDich);

    // Tìm hóa đơn theo mã hóa đơn
    Optional<HoaDon> findByMaHoaDon(String maHoaDon);

    // Tìm hóa đơn theo mã hóa đơn và khách hàng
    Optional<HoaDon> findByMaHoaDonAndKhachHang_Id(
            String maHoaDon,
            Integer idKhachHang
    );


    // Khóa dòng hóa đơn trong giao dịch ghi để tuần tự hóa thanh toán và hoàn kho.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT h FROM HoaDon h WHERE h.id = :id")
    Optional<HoaDon> findByIdForUpdate(@Param("id") Integer id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT h FROM HoaDon h WHERE h.maHoaDon = :ma")
    Optional<HoaDon> findByMaForUpdate(@Param("ma") String ma);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT h FROM HoaDon h WHERE h.maHoaDon = :ma AND h.khachHang.id = :idKh")
    Optional<HoaDon> findByMaAndKhachForUpdate(@Param("ma") String ma, @Param("idKh") Integer idKh);


    // =====================================================
    // 2. HÓA ĐƠN CỦA KHÁCH HÀNG
    // =====================================================

    // Lấy danh sách hóa đơn của khách hàng có phân trang
    Page<HoaDon> findByKhachHang_Id(
            Integer idKhachHang,
            Pageable pageable
    );

    // Lấy hóa đơn theo khách hàng và trạng thái
    Page<HoaDon> findByKhachHang_IdAndTrangThai(
            Integer idKhachHang,
            String trangThai,
            Pageable pageable
    );


    // =====================================================
    // 3. CẬP NHẬT TRẠNG THÁI HÓA ĐƠN
    // =====================================================

    // Chỉ đổi trạng thái nếu hóa đơn vẫn đang ở trạng thái cũ.
    // Trả về 1 nếu cập nhật thành công, 0 nếu không cập nhật được.
    @Modifying(
            clearAutomatically = true,
            flushAutomatically = true
    )
    @Query("""
        UPDATE HoaDon h
        SET h.trangThai = :moi
        WHERE h.id = :id
          AND h.trangThai = :cu
    """)
    int doiTrangThai(
            @Param("id") Integer id,
            @Param("cu") String cu,
            @Param("moi") String moi
    );


    // =====================================================
    // 4. TÌM KIẾM VÀ LỌC HÓA ĐƠN ADMIN
    // =====================================================

    // Tìm kiếm theo:
    // - Mã hóa đơn
    // - Tên người nhận
    // - Số điện thoại người nhận
    // - Trạng thái hóa đơn
    // - Trạng thái thanh toán
    // - Hình thức mua hàng
    // - Khoảng thời gian tạo hóa đơn
    //
    // Đồng thời lấy thông tin khách hàng, nhân viên và giảm giá.

    @Query("""
        SELECT h FROM HoaDon h
        LEFT JOIN FETCH h.khachHang kh
        LEFT JOIN FETCH h.nhanVien nv
        LEFT JOIN FETCH h.giamGia gg
        WHERE (
            :keyword IS NULL OR :keyword = ''
            OR LOWER(h.maHoaDon) LIKE LOWER(CONCAT('%', :keyword, '%'))
            OR LOWER(h.tenNguoiNhan) LIKE LOWER(CONCAT('%', :keyword, '%'))
            OR h.sdtNguoiNhan LIKE CONCAT('%', :keyword, '%')
        )
        AND (
            :trangThai IS NULL OR :trangThai = ''
            OR h.trangThai = :trangThai
        )
        AND (
            :trangThaiThanhToan IS NULL OR :trangThaiThanhToan = ''
            OR h.trangThaiThanhToan = :trangThaiThanhToan
        )
        AND (
            :hinhThucMuaHang IS NULL OR :hinhThucMuaHang = ''
            OR h.hinhThucMuaHang = :hinhThucMuaHang
        )
        AND (
            :tuNgay IS NULL OR h.ngayTao >= :tuNgay
        )
        AND (
            :denNgay IS NULL OR h.ngayTao < :denNgay
        )
        ORDER BY h.ngayTao DESC, h.id DESC
    """)
    List<HoaDon> searchAdminOrders(
            @Param("keyword") String keyword,
            @Param("trangThai") String trangThai,
            @Param("trangThaiThanhToan") String trangThaiThanhToan,
            @Param("hinhThucMuaHang") String hinhThucMuaHang,
            @Param("tuNgay") LocalDateTime tuNgay,
            @Param("denNgay") LocalDateTime denNgay
    );


    // =====================================================
    // 5. LẤY CHI TIẾT HÓA ĐƠN
    // =====================================================

    // Lấy hóa đơn kèm thông tin khách hàng, nhân viên và giảm giá
    @Query("""
        SELECT h FROM HoaDon h
        LEFT JOIN FETCH h.khachHang kh
        LEFT JOIN FETCH h.nhanVien nv
        LEFT JOIN FETCH h.giamGia gg
        WHERE h.id = :id
    """)
    Optional<HoaDon> findDetailById(
            @Param("id") Integer id
    );


    // =====================================================
    // 6. THANH TOÁN QR / CHUYỂN KHOẢN
    // =====================================================

    // Lấy danh sách ID hóa đơn QR đang chờ thanh toán
    // và đã quá hạn.
    @Query("""
        SELECT h.id
        FROM HoaDon h
        WHERE h.phuongThucThanhToan = :pt
          AND h.trangThaiThanhToan = :tt
          AND h.trangThai = :trangThai
          AND h.ngayTao <= :han
    """)
    List<Integer> findQuaHan(
            @Param("pt") String phuongThuc,
            @Param("tt") String trangThaiThanhToan,
            @Param("trangThai") String trangThai,
            @Param("han") LocalDateTime han
    );


    // Xóa hẳn hóa đơn nhưng CHỈ khi vẫn đang "Chờ thanh toán" (đơn VNPay quá hạn).
    // Trả về 1 nếu xóa được, 0 nếu khách vừa thanh toán xong hoặc đơn đã đổi trạng thái.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM HoaDon h WHERE h.id = :id AND h.trangThaiThanhToan = :tt")
    int xoaNeuChoThanhToan(@Param("id") Integer id, @Param("tt") String trangThaiThanhToan);

    // Cập nhật trạng thái thanh toán có điều kiện.
    // Tránh webhook gọi nhiều lần ghi đè trạng thái đã cập nhật.
    //
    // Trả về:
    // 1: Cập nhật thành công.
    // 0: Trạng thái hiện tại không khớp hoặc hóa đơn không tồn tại.

    @Modifying(
            clearAutomatically = true,
            flushAutomatically = true
    )
    @Query("""
        UPDATE HoaDon h
        SET h.trangThaiThanhToan = :moi,
            h.maGiaoDich = :gd,
            h.phuongThucThanhToanOnline = :kenh
        WHERE h.id = :id
          AND h.trangThaiThanhToan = :cu
    """)
    int capNhatThanhToan(
            @Param("id") Integer id,
            @Param("cu") String cu,
            @Param("moi") String moi,
            @Param("gd") String maGiaoDich,
            @Param("kenh") String kenh
    );

}
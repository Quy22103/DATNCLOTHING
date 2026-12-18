package com.example.datn.dto;

import java.math.BigDecimal;

public record ThongKeKpiResponse(
        BigDecimal tongDoanhThu,          // Tổng tiền các đơn Đã hoàn thành
        BigDecimal loiNhuanBanHang,       // Doanh thu thuần = tiền trước giảm - tiền giảm giá
        long tongSoDonHang,               // Tổng số đơn bán hợp lệ trong kỳ
        long soDonHoanThanh,              // Số đơn Đã hoàn thành
        long soDonHoanTra,                // Số đơn giao thất bại được hoàn trả về kho
        BigDecimal giaTriTrungBinhDon,    // AOV = tổng doanh thu / số đơn hoàn thành
        long tongSanPhamDaBan,            // Tổng số lượng áo đã bán (đơn Đã hoàn thành)
        BigDecimal doanhThuHomNay,        // Doanh thu các đơn hoàn thành trong ngày
        long soDonChoXuLy                 // Số đơn chờ xác nhận
) {
}

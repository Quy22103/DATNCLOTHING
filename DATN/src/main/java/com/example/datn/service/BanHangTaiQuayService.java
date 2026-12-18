package com.example.datn.service;

import com.example.datn.entity.*;
import com.example.datn.repository.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class BanHangTaiQuayService {
    private static final String POS_PREFIX = "POS";
    private static final String POS_HOLD_PREFIX = "POS_HOLD_UNTIL:";
    private static final String POS = "Tại quầy";
    private static final String CHO_XAC_NHAN = HoaDonAdminService.CHO_XAC_NHAN;
    private static final String DA_HOAN_THANH = HoaDonAdminService.DA_HOAN_THANH;
    private static final String DA_HUY = HoaDonAdminService.DA_HUY;
    private static final String CHUA_THANH_TOAN = "Chưa thanh toán";
    private static final String DA_THANH_TOAN = "Đã thanh toán";
    private static final long HOLD_MINUTES = 60;
    private static final DateTimeFormatter HOLD_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final SanPhamChiTietRepository variants;
    private final HoaDonRepository orders;
    private final HoaDonChiTietRepository details;
    private final GiamGiaRepository vouchers;
    private final KhachHangRepository customers;
    private final GiamGiaService discountService;
    private final EntityManager em;

    public record Product(Integer id, String ma, String maSP, String ten, String danhMuc, String thuongHieu,
                          String mau, String size, String anh, int ton, BigDecimal gia, BigDecimal giaGoc) {}
    public record Customer(Integer id, String ten, String sdt) {}
    public record Item(Integer id, Integer qty) {}
    public record Request(List<Item> items, Integer customerId, String voucher, String method,
                          BigDecimal received, BigDecimal expectedTotal, String requestId, String transferRef) {}
    public record CartRequest(List<Item> items, Integer customerId, String voucher) {}
    public record DraftView(String requestId, List<Item> items, Integer customerId, String customerName,
                            String customerPhone, String voucher, BigDecimal subtotal,
                            BigDecimal discount, BigDecimal total) {}
    public record Voucher(String code, String name, BigDecimal discount) {}
    public record Quote(BigDecimal subtotal, BigDecimal discount, BigDecimal total, List<Voucher> vouchers) {}
    public record Receipt(Integer id, String code, BigDecimal total) {}
    private record Line(SanPhamChiTiet variant, int qty, BigDecimal price) {}
    private record Calculation(List<Line> lines, Quote quote, GiamGia voucher) {}

    @Transactional(readOnly = true)
    public List<Product> products() {
        LocalDate today = LocalDate.now();
        return variants.findAllActive().stream().map(v -> new Product(v.getId(), v.getMaAoChiTiet(),
                v.getSanPham().getMaAo(), v.getSanPham().getTenAo(),
                v.getSanPham().getDanhMuc() == null ? "" : v.getSanPham().getDanhMuc().getTenDanhMuc(),
                v.getSanPham().getThuongHieu() == null ? "" : v.getSanPham().getThuongHieu().getTenThuongHieu(),
                v.getMauSac().getTenMau(), v.getKichThuoc().getTenKichThuoc(), v.getAnhUrl(),
                v.getSoLuong() == null ? 0 : v.getSoLuong(), GiaKhuyenMaiService.giaSauKhuyenMai(v, today), v.getGiaBan())).toList();
    }

    @Transactional(readOnly = true)
    public List<Customer> searchCustomers(String keyword) {
        String key = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        if (key.length() < 2) return List.of();
        return em.createQuery("select k from KhachHang k where k.trangThai = true and (lower(k.hoVaTen) like :key or k.soDienThoai like :key or lower(k.maKhachHang) like :key) order by k.id desc", KhachHang.class)
                .setParameter("key", "%" + key + "%").setMaxResults(25).getResultList().stream()
                .map(k -> new Customer(k.getId(), k.getHoVaTen(), k.getSoDienThoai())).toList();
    }

    /** Báo giá có cộng lại số lượng mà chính hóa đơn POS này đang giữ. */
    @Transactional(readOnly = true)
    public Quote quote(Integer staffId, Request request) {
        HoaDon draft = null;
        if (request != null && request.requestId() != null && !request.requestId().isBlank()) {
            validateRequestId(request.requestId());
            draft = findByCode(posCode(request.requestId()), false);
            if (draft != null) assertOwnedActiveDraft(draft, staffId);
        }
        return calculate(request, draft).quote();
    }

    /**
     * Đồng bộ toàn bộ giỏ POS với HoaDonChiTiet. Chỉ phần chênh lệch số lượng mới làm thay đổi kho.
     * Không tạo Entity/Repository mới: bản ghi giữ hàng chính là HoaDon đang Chờ xác nhận.
     */
    @Transactional
    public DraftView updateDraftCart(Integer staffId, String requestId, CartRequest request) {
        validateRequestId(requestId);
        NhanVien staff = lockStaff(staffId);
        String code = posCode(requestId);
        Map<Integer, Integer> desired = normalizeItems(request == null ? null : request.items());
        HoaDon draft = findByCode(code, true);

        if (draft != null) {
            assertOwnedActiveDraft(draft, staffId);
        }

        if (desired.isEmpty()) {
            if (draft != null) cancelDraftInternal(draft, "Đã xóa toàn bộ sản phẩm khỏi giỏ POS");
            return new DraftView(requestId, List.of(), null, null, null, null,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }

        if (draft == null) {
            draft = new HoaDon();
            draft.setMaHoaDon(code);
            draft.setNhanVien(staff);
            draft.setHinhThucMuaHang(POS);
            draft.setTrangThai(CHO_XAC_NHAN);
            draft.setTrangThaiThanhToan(CHUA_THANH_TOAN);
            draft.setPhuongThucThanhToan("Tiền mặt"); // Giá trị tạm, được thay bằng phương thức thực tế khi checkout.
            draft.setDiaChiGiaoHang("Nhận hàng tại quầy");
            draft.setTenNguoiNhan("Khách lẻ");
            draft.setSdtNguoiNhan("");
            draft.setTienTruocGiam(BigDecimal.ZERO);
            draft.setTienGiamGia(BigDecimal.ZERO);
            draft.setPhiGiaoHang(BigDecimal.ZERO);
            draft.setTongTien(BigDecimal.ZERO);
            draft.setGhiChu(expiryMarker());
            orders.saveAndFlush(draft);
        }

        List<HoaDonChiTiet> oldDetails = details.findByOrderIds(List.of(draft.getId()));
        Map<Integer, HoaDonChiTiet> oldByVariant = oldDetails.stream().collect(Collectors.toMap(
                d -> d.getSanPhamChiTiet().getId(), d -> d, (a, b) -> a, LinkedHashMap::new));

        // Tăng/giảm số lượng theo chênh lệch, xử lý biến thể theo ID tăng dần để giảm nguy cơ deadlock.
        for (Map.Entry<Integer, Integer> entry : desired.entrySet()) {
            Integer variantId = entry.getKey();
            int newQty = entry.getValue();
            HoaDonChiTiet old = oldByVariant.remove(variantId);
            int oldQty = old == null ? 0 : old.getSoLuong();
            SanPhamChiTiet variant = variants.findById(variantId)
                    .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy biến thể ID " + variantId));
            if (!Boolean.TRUE.equals(variant.getTrangThai()) || !Boolean.TRUE.equals(variant.getSanPham().getTrangThai())) {
                throw new IllegalArgumentException("Sản phẩm đã ngừng kinh doanh: " + variant.getMaAoChiTiet());
            }

            int delta = newQty - oldQty;
            if (delta > 0 && variants.tryDeduct(variantId, delta) != 1) {
                throw new IllegalArgumentException("Tồn kho không đủ để giữ thêm " + variant.getMaAoChiTiet());
            }
            if (delta < 0) variants.hoanKho(variantId, -delta);

            HoaDonChiTiet line = old == null ? new HoaDonChiTiet() : old;
            line.setHoaDon(draft);
            line.setSanPhamChiTiet(variant);
            line.setSoLuong(newQty);
            if (line.getDonGia() == null) {
                line.setDonGia(GiaKhuyenMaiService.giaSauKhuyenMai(variant, LocalDate.now()).setScale(2, RoundingMode.HALF_UP));
            }
            details.save(line);
        }

        // Những dòng bị xóa khỏi giỏ phải được cộng trả kho trước khi xóa chi tiết.
        oldByVariant.values().stream()
                .sorted(Comparator.comparingInt(d -> d.getSanPhamChiTiet().getId()))
                .forEach(removed -> {
                    variants.hoanKho(removed.getSanPhamChiTiet().getId(), removed.getSoLuong());
                    details.delete(removed);
                });

        em.flush();
        em.clear();

        HoaDon freshDraft = findByCode(code, true);
        assertOwnedActiveDraft(freshDraft, staffId);
        Request quoteRequest = new Request(toItems(desired), request == null ? null : request.customerId(),
                request == null ? null : request.voucher(), null, null, null, requestId, null);
        Calculation calculation = calculate(quoteRequest, freshDraft);
        Map<Integer, HoaDonChiTiet> savedDetails = details.findByOrderIds(List.of(freshDraft.getId())).stream()
                .collect(Collectors.toMap(d -> d.getSanPhamChiTiet().getId(), d -> d));
        for (Line line : calculation.lines()) {
            HoaDonChiTiet detail = savedDetails.get(line.variant().getId());
            detail.setDonGia(line.price());
            details.save(detail);
        }

        KhachHang customer = resolveCustomer(quoteRequest.customerId());
        freshDraft.setKhachHang(customer);
        freshDraft.setGiamGia(calculation.voucher()); // Chưa trừ lượt voucher cho tới khi thanh toán.
        freshDraft.setTenNguoiNhan(customer == null ? "Khách lẻ" : customer.getHoVaTen());
        freshDraft.setSdtNguoiNhan(customer == null || customer.getSoDienThoai() == null ? "" : customer.getSoDienThoai());
        freshDraft.setTienTruocGiam(calculation.quote().subtotal());
        freshDraft.setTienGiamGia(calculation.quote().discount());
        freshDraft.setPhiGiaoHang(BigDecimal.ZERO);
        freshDraft.setTongTien(calculation.quote().total());
        freshDraft.setGhiChu(expiryMarker());
        orders.save(freshDraft);
        em.flush();
        return toDraftView(freshDraft, details.findByOrderIds(List.of(freshDraft.getId())));
    }

    @Transactional(readOnly = true)
    public List<DraftView> getOpenDrafts(Integer staffId) {
        List<HoaDon> open = em.createQuery("""
                select h from HoaDon h
                left join fetch h.khachHang
                left join fetch h.giamGia
                where h.nhanVien.id = :staffId
                  and h.hinhThucMuaHang = :pos
                  and h.trangThai = :waiting
                  and h.trangThaiThanhToan = :unpaid
                order by h.ngayTao desc, h.id desc
                """, HoaDon.class)
                .setParameter("staffId", staffId)
                .setParameter("pos", POS)
                .setParameter("waiting", CHO_XAC_NHAN)
                .setParameter("unpaid", CHUA_THANH_TOAN)
                .getResultList();
        List<DraftView> result = new ArrayList<>();
        for (HoaDon h : open) {
            List<HoaDonChiTiet> lines = details.findByOrderIds(List.of(h.getId()));
            if (!lines.isEmpty()) result.add(toDraftView(h, lines));
        }
        return result;
    }

    @Transactional
    public void cancelDraft(Integer staffId, String requestId) {
        validateRequestId(requestId);
        lockStaff(staffId);
        HoaDon draft = findByCode(posCode(requestId), true);
        if (draft == null || DA_HUY.equals(draft.getTrangThai())) return;
        assertOwnedActiveDraft(draft, staffId);
        cancelDraftInternal(draft, "Nhân viên hủy hóa đơn chờ tại quầy");
    }

    /** Checkout chỉ hoàn tất hóa đơn đã giữ hàng; tuyệt đối không trừ kho lần thứ hai. */
    @Transactional
    public Receipt checkout(Integer staffId, Request r) {
        if (r == null || r.requestId() == null) throw new IllegalArgumentException("Thiếu mã hóa đơn POS");
        validateRequestId(r.requestId());
        lockStaff(staffId);
        String code = posCode(r.requestId());
        HoaDon h = findByCode(code, true);
        if (h == null) throw new IllegalArgumentException("Hóa đơn chưa giữ sản phẩm trong hệ thống. Vui lòng thêm lại sản phẩm.");

        // Gửi lại cùng request sau khi đã thanh toán chỉ trả về hóa đơn cũ, không tạo/trừ kho lần nữa.
        if (DA_HOAN_THANH.equals(h.getTrangThai()) && DA_THANH_TOAN.equals(h.getTrangThaiThanhToan())) {
            if (h.getNhanVien() == null || !staffId.equals(h.getNhanVien().getId())) throw new IllegalArgumentException("Mã hóa đơn không hợp lệ");
            return new Receipt(h.getId(), h.getMaHoaDon(), h.getTongTien());
        }
        assertOwnedActiveDraft(h, staffId);

        List<HoaDonChiTiet> savedDetails = details.findByOrderIds(List.of(h.getId()));
        if (savedDetails.isEmpty()) throw new IllegalArgumentException("Giỏ hàng đang trống");
        Map<Integer, Integer> persistedItems = savedDetails.stream().collect(Collectors.toMap(
                d -> d.getSanPhamChiTiet().getId(), HoaDonChiTiet::getSoLuong, Integer::sum, TreeMap::new));
        Map<Integer, Integer> requestedItems = normalizeItems(r.items());
        if (!persistedItems.equals(requestedItems)) {
            throw new IllegalArgumentException("Giỏ hàng đã thay đổi. Vui lòng tải lại báo giá trước khi thanh toán.");
        }

        Calculation c = calculate(r, h);
        Quote q = c.quote();
        if (r.expectedTotal() == null || q.total().compareTo(r.expectedTotal()) != 0)
            throw new IllegalArgumentException("Giá đã thay đổi. Vui lòng báo giá lại trước khi thanh toán");
        boolean cash = "Tiền mặt".equals(r.method());
        if (!cash && !"Chuyển khoản".equals(r.method())) throw new IllegalArgumentException("Phương thức thanh toán không hợp lệ");
        if (cash && (r.received() == null || r.received().compareTo(q.total()) < 0)) throw new IllegalArgumentException("Tiền khách đưa chưa đủ");
        if (!cash && (r.transferRef() == null || r.transferRef().isBlank() || r.transferRef().length() > 50))
            throw new IllegalArgumentException("Nhập mã giao dịch chuyển khoản đã đối soát (tối đa 50 ký tự)");

        KhachHang customer = resolveCustomer(r.customerId());
        if (c.voucher() != null && vouchers.tryUse(c.voucher().getId()) != 1)
            throw new IllegalArgumentException("Phiếu giảm giá vừa hết lượt");

        Map<Integer, BigDecimal> prices = c.lines().stream().collect(Collectors.toMap(l -> l.variant().getId(), Line::price));
        for (HoaDonChiTiet detail : savedDetails) {
            BigDecimal price = prices.get(detail.getSanPhamChiTiet().getId());
            if (price == null) throw new IllegalArgumentException("Chi tiết hóa đơn không khớp giỏ hàng");
            detail.setDonGia(price);
            details.save(detail);
        }

        h.setKhachHang(customer);
        h.setGiamGia(c.voucher());
        h.setTenNguoiNhan(customer == null ? "Khách lẻ" : customer.getHoVaTen());
        h.setSdtNguoiNhan(customer == null || customer.getSoDienThoai() == null ? "" : customer.getSoDienThoai());
        h.setDiaChiGiaoHang("Nhận hàng tại quầy");
        h.setHinhThucMuaHang(POS);
        h.setPhuongThucThanhToan(r.method());
        h.setTrangThaiThanhToan(DA_THANH_TOAN);
        h.setMaGiaoDich(cash ? null : r.transferRef().trim());
        h.setTienTruocGiam(q.subtotal());
        h.setTienGiamGia(q.discount());
        h.setPhiGiaoHang(BigDecimal.ZERO);
        h.setTongTien(q.total());
        h.setTrangThai(DA_HOAN_THANH);
        h.setGhiChu("Thanh toán tại quầy");
        orders.save(h);
        return new Receipt(h.getId(), h.getMaHoaDon(), q.total());
    }

    /** Tự hoàn kho các hóa đơn POS bị bỏ quên sau 60 phút kể từ thao tác gần nhất. */
    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    @Transactional
    public void releaseExpiredDrafts() {
        List<HoaDon> open = em.createQuery("""
                select h from HoaDon h
                where h.hinhThucMuaHang = :pos
                  and h.trangThai = :waiting
                  and h.trangThaiThanhToan = :unpaid
                  and h.ghiChu like :marker
                """, HoaDon.class)
                .setParameter("pos", POS)
                .setParameter("waiting", CHO_XAC_NHAN)
                .setParameter("unpaid", CHUA_THANH_TOAN)
                .setParameter("marker", POS_HOLD_PREFIX + "%")
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList();
        LocalDateTime now = LocalDateTime.now();
        for (HoaDon h : open) {
            try {
                String note = h.getGhiChu();
                LocalDateTime deadline = LocalDateTime.parse(note.substring(POS_HOLD_PREFIX.length()), HOLD_FORMAT);
                if (!deadline.isAfter(now)) cancelDraftInternal(h, "Hệ thống tự giải phóng hàng do hóa đơn POS hết hạn");
            } catch (java.time.format.DateTimeParseException invalidMarker) {
                // Dữ liệu ghi chú không hợp lệ thì không tự ý hoàn kho để tránh trả hàng hai lần.
            }
        }
    }

    private Calculation calculate(Request r, HoaDon reservation) {
        if (r == null || r.items() == null || r.items().isEmpty() || r.items().size() > 200)
            throw new IllegalArgumentException("Giỏ hàng trống hoặc quá nhiều dòng sản phẩm");
        Map<Integer, Integer> quantities = normalizeItems(r.items());
        if (quantities.isEmpty()) throw new IllegalArgumentException("Giỏ hàng trống");

        Map<Integer, Integer> held = new HashMap<>();
        if (reservation != null) {
            details.findByOrderIds(List.of(reservation.getId())).forEach(d ->
                    held.put(d.getSanPhamChiTiet().getId(), d.getSoLuong()));
        }

        LocalDate today = LocalDate.now();
        List<Line> lines = new ArrayList<>();
        BigDecimal subtotal = BigDecimal.ZERO;
        for (Map.Entry<Integer, Integer> e : quantities.entrySet()) {
            SanPhamChiTiet v = variants.findById(e.getKey()).orElseThrow(() -> new IllegalArgumentException("Không tìm thấy biến thể"));
            int available = v.getSoLuong() == null ? 0 : v.getSoLuong();
            int ownHeld = held.getOrDefault(e.getKey(), 0);
            if (!Boolean.TRUE.equals(v.getTrangThai()) || !Boolean.TRUE.equals(v.getSanPham().getTrangThai())
                    || available + ownHeld < e.getValue()) {
                throw new IllegalArgumentException("Không đủ tồn kho hoặc ngừng bán: " + v.getMaAoChiTiet());
            }
            BigDecimal price = GiaKhuyenMaiService.giaSauKhuyenMai(v, today).setScale(2, RoundingMode.HALF_UP);
            if (price.signum() < 0 || v.getGiaBan() == null) throw new IllegalArgumentException("Giá bán không hợp lệ");
            lines.add(new Line(v, e.getValue(), price));
            subtotal = subtotal.add(price.multiply(BigDecimal.valueOf(e.getValue())));
        }
        final BigDecimal base = subtotal;
        List<GiamGia> availableVouchers = vouchers.findAvailableVouchers(base, today);
        List<Voucher> options = availableVouchers.stream().map(g -> new Voucher(g.getMaGiamGia(), g.getTenGiamGia(), discountService.calculateDiscountAmount(g, base))).toList();
        GiamGia selected = null;
        if (r.voucher() != null && !r.voucher().isBlank()) {
            selected = availableVouchers.stream().filter(g -> g.getMaGiamGia().equalsIgnoreCase(r.voucher().trim())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Phiếu giảm giá không còn đủ điều kiện"));
        }
        BigDecimal discount = selected == null ? BigDecimal.ZERO : discountService.calculateDiscountAmount(selected, base);
        return new Calculation(lines, new Quote(base, discount, base.subtract(discount), options), selected);
    }

    private Map<Integer, Integer> normalizeItems(List<Item> items) {
        Map<Integer, Integer> quantities = new TreeMap<>();
        if (items == null) return quantities;
        if (items.size() > 200) throw new IllegalArgumentException("Giỏ hàng có quá nhiều dòng sản phẩm");
        for (Item item : items) {
            if (item == null || item.id() == null || item.qty() == null || item.qty() < 1 || item.qty() > 99)
                throw new IllegalArgumentException("Số lượng sản phẩm không hợp lệ");
            if (quantities.merge(item.id(), item.qty(), Integer::sum) > 99)
                throw new IllegalArgumentException("Mỗi biến thể tối đa 99 sản phẩm trong một hóa đơn");
        }
        return quantities;
    }

    private List<Item> toItems(Map<Integer, Integer> quantities) {
        return quantities.entrySet().stream().map(e -> new Item(e.getKey(), e.getValue())).toList();
    }

    private NhanVien lockStaff(Integer staffId) {
        NhanVien staff = em.find(NhanVien.class, staffId, LockModeType.PESSIMISTIC_WRITE);
        if (staff == null || !Boolean.TRUE.equals(staff.getTrangThai())) throw new IllegalArgumentException("Nhân viên không hợp lệ");
        return staff;
    }

    private HoaDon findByCode(String code, boolean lock) {
        TypedQuery<HoaDon> query = em.createQuery("select h from HoaDon h where h.maHoaDon = :code", HoaDon.class)
                .setParameter("code", code).setMaxResults(1);
        if (lock) query.setLockMode(LockModeType.PESSIMISTIC_WRITE);
        List<HoaDon> rows = query.getResultList();
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void assertOwnedActiveDraft(HoaDon h, Integer staffId) {
        if (h.getNhanVien() == null || !staffId.equals(h.getNhanVien().getId()) || !POS.equals(h.getHinhThucMuaHang()))
            throw new IllegalArgumentException("Hóa đơn chờ không thuộc nhân viên hiện tại");
        if (!CHO_XAC_NHAN.equals(h.getTrangThai()) || !CHUA_THANH_TOAN.equals(h.getTrangThaiThanhToan()))
            throw new IllegalArgumentException("Hóa đơn chờ đã được thanh toán, hủy hoặc hết hạn");
    }

    private KhachHang resolveCustomer(Integer customerId) {
        return customerId == null ? null : customers.findById(customerId)
                                           .filter(k -> Boolean.TRUE.equals(k.getTrangThai()))
                                           .orElseThrow(() -> new IllegalArgumentException("Khách hàng không hợp lệ"));
    }

    private void cancelDraftInternal(HoaDon h, String reason) {
        if (DA_HUY.equals(h.getTrangThai())) return;
        if (!POS.equals(h.getHinhThucMuaHang()) || !CHO_XAC_NHAN.equals(h.getTrangThai()) || !CHUA_THANH_TOAN.equals(h.getTrangThaiThanhToan()))
            throw new IllegalArgumentException("Chỉ được hủy hóa đơn POS đang giữ hàng");
        List<HoaDonChiTiet> lines = details.findByOrderIds(List.of(h.getId()));
        lines.stream().sorted(Comparator.comparingInt(d -> d.getSanPhamChiTiet().getId()))
                .forEach(d -> variants.hoanKho(d.getSanPhamChiTiet().getId(), d.getSoLuong()));
        h.setTrangThai(DA_HUY);
        h.setGhiChu(reason);
        orders.save(h);
    }

    private DraftView toDraftView(HoaDon h, List<HoaDonChiTiet> lines) {
        String requestId = h.getMaHoaDon() != null && h.getMaHoaDon().startsWith(POS_PREFIX)
                ? h.getMaHoaDon().substring(POS_PREFIX.length()) : h.getMaHoaDon();
        List<Item> items = lines.stream().map(d -> new Item(d.getSanPhamChiTiet().getId(), d.getSoLuong())).toList();
        KhachHang customer = h.getKhachHang();
        GiamGia voucher = h.getGiamGia();
        return new DraftView(requestId, items,
                customer == null ? null : customer.getId(),
                customer == null ? null : customer.getHoVaTen(),
                customer == null ? null : customer.getSoDienThoai(),
                voucher == null ? null : voucher.getMaGiamGia(),
                zeroIfNull(h.getTienTruocGiam()), zeroIfNull(h.getTienGiamGia()), zeroIfNull(h.getTongTien()));
    }

    private BigDecimal zeroIfNull(BigDecimal value) { return value == null ? BigDecimal.ZERO : value; }
    private String posCode(String requestId) { return POS_PREFIX + requestId; }
    private void validateRequestId(String requestId) {
        if (requestId == null || !requestId.matches("[a-f0-9]{16}"))
            throw new IllegalArgumentException("Mã hóa đơn POS không hợp lệ");
    }
    private String expiryMarker() {
        return POS_HOLD_PREFIX + LocalDateTime.now().plusMinutes(HOLD_MINUTES).format(HOLD_FORMAT);
    }
}

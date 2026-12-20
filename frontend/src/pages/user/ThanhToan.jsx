import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, Navigate, useNavigate } from 'react-router-dom'
import { Modal } from 'antd'
import api from '../../api/axios'
import { useAuth } from '../../context/AuthContext'
import { useCart } from '../../context/CartContext'
import { imgUrl, vnd } from '../../data/products'
import ProductImage from '../../components/user/ProductImage'
import { layTinh, layXa, timTheoTen } from '../../data/diaChi'
import './ThanhToan.css'

const PHONE = /^(0|\+84)\d{9}$/
const EMPTY = { tenNguoiNhan: '', sdtNguoiNhan: '', tinhThanhPho: '', quanHuyen: '', xaPhuong: '', duong: '', ghiChu: '' }

function useDebounced(value, ms) {
    const [v, setV] = useState(value)
    useEffect(() => {
        const t = setTimeout(() => setV(value), ms)
        return () => clearTimeout(t)
    }, [value, ms])
    return v
}

export default function ThanhToan() {
    const { user } = useAuth()
    const { items, canCheckout, loading, clear, refresh, notices } = useCart()
    const navigate = useNavigate()

    const [form, setForm] = useState(EMPTY)
    const [addresses, setAddresses] = useState([])
    const [saveAddr, setSaveAddr] = useState(true)
    const [codeInput, setCodeInput] = useState('')
    const [applied, setApplied] = useState('')
    const [codeMsg, setCodeMsg] = useState('')
    const [quote, setQuote] = useState(null)
    const [quoteError, setQuoteError] = useState('')
    const [retry, setRetry] = useState(0)
    const [review, setReview] = useState(null)
    const submitting = useRef(false)
    const [error, setError] = useState('')
    const [busy, setBusy] = useState(false)
    const [method, setMethod] = useState('COD')
    const [tinhList, setTinhList] = useState([])
    const [xaList, setXaList] = useState([])
    const [maTinh, setMaTinh] = useState('')
    const [diaChiMsg, setDiaChiMsg] = useState('')
    const [calc, setCalc] = useState(false)
    const lastTinh = useRef('')

    const payload = items.map(i => ({ idBienThe: i.id, soLuong: i.soLuong }))
    // Địa chỉ đổi thì tính lại phí ship (chờ 0,7 giây sau lần gõ cuối để không gọi liên tục)
    const liveAddr = JSON.stringify([form.tinhThanhPho, form.xaPhuong, form.duong.trim()])
    const addrKey = useDebounced(liveAddr, 700)
    // Giữ nguyên báo giá khi chỉ thay đổi họ tên, điện thoại hoặc ghi chú.
    const key = JSON.stringify({ userId: user?.id, items: payload, maGiamGia: applied || null, addrKey, retry })
    const pending = calc || addrKey !== liveAddr
    const ready = !pending && !loading && canCheckout && !notices.length && quote?.key === key

    // Danh sách tỉnh/thành từ API địa chỉ
    useEffect(() => {
        layTinh().then(setTinhList)
            .catch(() => setDiaChiMsg('Không tải được danh sách tỉnh/thành, vui lòng kiểm tra mạng rồi tải lại trang'))
    }, [])

    const chonTinh = async code => {
        const t = tinhList.find(x => String(x.code) === String(code))
        lastTinh.current = String(code)
        setDiaChiMsg('')
        setMaTinh(String(code))
        setXaList([])
        setForm(f => ({ ...f, tinhThanhPho: t ? t.name : '', xaPhuong: '' }))
        if (!code) return
        try {
            const xs = await layXa(code)
            if (lastTinh.current === String(code)) setXaList(xs)
        } catch {
            setDiaChiMsg('Không tải được danh sách phường/xã, vui lòng chọn lại tỉnh/thành')
        }
    }

    // Áp địa chỉ đã lưu (lưu theo tên) vào hai ô chọn; địa chỉ theo địa giới cũ không khớp thì yêu cầu chọn lại
    const apDungDiaChi = useCallback(async a => {
        setDiaChiMsg('')
        try {
            const ds = await layTinh()
            setTinhList(ds)
            const t = timTheoTen(ds, a.tinhThanhPho)
            if (!t) {
                lastTinh.current = ''
                setMaTinh(''); setXaList([])
                setForm(f => ({ ...f, tinhThanhPho: '', xaPhuong: '', duong: a.duong }))
                setDiaChiMsg('Địa chỉ đã lưu theo địa giới cũ, vui lòng chọn lại Tỉnh/Thành phố và Phường/Xã')
                return
            }
            lastTinh.current = String(t.code)
            const xs = await layXa(t.code)
            if (lastTinh.current !== String(t.code)) return
            const x = timTheoTen(xs, a.xaPhuong)
            setMaTinh(String(t.code)); setXaList(xs)
            setForm(f => ({ ...f, tinhThanhPho: t.name, xaPhuong: x ? x.name : '', duong: a.duong }))
            if (!x) setDiaChiMsg('Phường/Xã của địa chỉ đã lưu đã đổi theo địa giới mới, vui lòng chọn lại Phường/Xã')
        } catch {
            setDiaChiMsg('Không tải được danh sách địa chỉ, vui lòng thử lại')
        }
    }, [])

    // Điền sẵn họ tên, số điện thoại và địa chỉ mặc định
    useEffect(() => {
        if (!user) return
        let ignore = false
        Promise.all([api.get('/user/tai-khoan'), api.get('/user/dia-chi')])
            .then(([tk, dc]) => {
                if (ignore) return
                const def = dc.data[0]
                setAddresses(dc.data)
                setForm(f => ({ ...f, tenNguoiNhan: tk.data.hoVaTen, sdtNguoiNhan: tk.data.soDienThoai }))
                if (def) apDungDiaChi(def)
            })
            .catch(() => {})
        return () => { ignore = true }
    }, [user, apDungDiaChi])

    // Tính tiền ở server (giá, phí vận chuyển theo khoảng cách, mã giảm giá)
    useEffect(() => {
        const { userId, items, maGiamGia, addrKey } = JSON.parse(key)
        if (userId == null || !items.length) return
        let ignore = false
        const [tinh, xa, duong] = JSON.parse(addrKey)
        setCalc(true)
        setQuoteError('')
        api.post('/user/dat-hang/tinh-tien', {
            items, maGiamGia,
            tinhThanhPho: tinh || null, xaPhuong: xa || null, duong: duong || null,
        })
            .then(({ data }) => { if (!ignore) setQuote({ ...data, key }) })
            .catch(e => {
                if (ignore) return
                const msg = e.response?.data?.message ?? 'Không tính được đơn hàng'
                setQuote(null)
                if (maGiamGia) { setApplied(''); setCodeMsg(msg) } else setQuoteError(msg)
            })
            .finally(() => { if (!ignore) setCalc(false) })
        return () => { ignore = true }
    }, [key])

    if (!user) return <Navigate to="/dang-nhap" replace state={{ from: '/thanh-toan' }} />

    if (items.length === 0) {
        return (
            <div className="wrap">
                <h1 className="page-title">Thanh toán</h1>
                <p className="muted" style={{ marginBottom: 24 }}>Giỏ hàng của bạn đang trống.</p>
                <Link to="/" className="btn">Tiếp tục mua sắm</Link>
            </div>
        )
    }

    const set = k => e => setForm(f => ({ ...f, [k]: e.target.value }))

    const pickAddress = e => {
        const a = addresses.find(x => String(x.id) === e.target.value)
        if (a) apDungDiaChi(a)
    }

    const applyCode = () => { setCodeMsg(''); setApplied(codeInput.trim()) }
    const removeCode = () => { setCodeMsg(''); setCodeInput(''); setApplied('') }

    const openReview = e => {
        e.preventDefault()
        if (!ready || review || submitting.current) return
        setError('')
        const phone = form.sdtNguoiNhan.replace(/\s+/g, '')
        if (!form.tenNguoiNhan.trim()) return setError('Vui lòng nhập họ tên người nhận')
        if (!PHONE.test(phone)) return setError('Số điện thoại không hợp lệ')
        if (!form.duong.trim()) return setError('Vui lòng nhập số nhà, tên đường')

        // Chỉ gửi đúng thông tin và số tiền mà khách đã xem.
        setReview({
            quote, items,
            body: {
                ...form, tenNguoiNhan: form.tenNguoiNhan.trim(), sdtNguoiNhan: phone,
                duong: form.duong.trim(), maGiamGia: applied || null,
                phuongThuc: method, luuDiaChi: saveAddr, items: payload,
                tongTienXacNhan: quote.tongTien,
            },
        })
    }

    const confirmOrder = async () => {
        if (!review || submitting.current) return
        if (!ready || review.quote !== quote) {
            setReview(null)
            setError('Giỏ hàng hoặc tổng tiền đã thay đổi. Vui lòng kiểm tra lại.')
            return
        }
        submitting.current = true
        setBusy(true)
        try {
            const { data } = await api.post('/user/dat-hang', review.body)
            if (review.body.phuongThuc === 'VNPAY') {
                // Lấy đường dẫn thanh toán rồi chuyển sang trang của VNPay (đơn tự hủy nếu quá 5 phút)
                try {
                    const { data: p } = await api.post(`/user/thanh-toan/${data.maHoaDon}/vnpay`)
                    clear()
                    window.location.href = p.paymentUrl
                } catch (err2) {
                    clear()
                    setError(err2.response?.data?.message ?? 'Không mở được trang thanh toán VNPay')
                    navigate('/tai-khoan/don-hang/' + data.maHoaDon, { replace: true })
                }
            } else {
                clear()
                navigate(`/dat-hang-thanh-cong/${data.maHoaDon}`, { replace: true, state: { tongTien: data.tongTien } })
            }
        } catch (err) {
            setError(err.response?.data?.message ?? 'Không đặt được hàng. Kiểm tra backend đã chạy chưa.')
            refresh()
            setRetry(n => n + 1)
        } finally {
            submitting.current = false
            setBusy(false)
            setReview(null)
        }
    }

    return (
        <div className="wrap">
            <h1 className="page-title">Thanh toán</h1>
            <form className="cart-grid" onSubmit={openReview}>
                <div>
                    <h2 className="sec">Thông tin giao hàng</h2>
                    {addresses.length > 0 && (
                        <label className="field">Chọn địa chỉ đã lưu
                            <select onChange={pickAddress} defaultValue="">
                                <option value="" disabled>-- Chọn --</option>
                                {addresses.map(a => (
                                    <option key={a.id} value={a.id}>
                                        {[a.duong, a.xaPhuong, a.quanHuyen, a.tinhThanhPho].filter(Boolean).join(', ')}{a.macDinh ? ' (mặc định)' : ''}
                                    </option>
                                ))}
                            </select>
                        </label>
                    )}
                    <div className="form-grid">
                        <label className="field">Họ tên người nhận
                            <input value={form.tenNguoiNhan} onChange={set('tenNguoiNhan')} required maxLength={100} />
                        </label>
                        <label className="field">Số điện thoại
                            <input value={form.sdtNguoiNhan} onChange={set('sdtNguoiNhan')} required maxLength={15} />
                        </label>
                        <label className="field">Tỉnh / Thành phố
                            <select value={maTinh} onChange={e => chonTinh(e.target.value)} required>
                                <option value="">-- Chọn Tỉnh / Thành phố --</option>
                                {tinhList.map(t => <option key={t.code} value={t.code}>{t.name}</option>)}
                            </select>
                        </label>
                        <label className="field">Phường / Xã
                            <select value={form.xaPhuong} onChange={set('xaPhuong')} required disabled={!maTinh}>
                                <option value="">-- Chọn Phường / Xã --</option>
                                {xaList.map(x => <option key={x.code} value={x.name}>{x.name}</option>)}
                            </select>
                        </label>
                        <label className="field wide">Số nhà, tên đường
                            <input value={form.duong} onChange={set('duong')} required maxLength={100} />
                            <small className="muted">Nhập càng chính xác thì phí vận chuyển tính theo khoảng cách càng sát.</small>
                        </label>
                        <label className="field wide">Ghi chú (không bắt buộc)
                            <input value={form.ghiChu} onChange={set('ghiChu')} maxLength={255} />
                        </label>
                    </div>
                    {diaChiMsg && <p className="warn">{diaChiMsg}</p>}
                    <label className="check">
                        <input type="checkbox" checked={saveAddr} onChange={e => setSaveAddr(e.target.checked)} /> Lưu địa chỉ này cho lần sau
                    </label>

                    <h2 className="sec">Phương thức thanh toán</h2>
                    <label className={`pay ${method === 'COD' ? 'on' : ''}`}>
                        <input type="radio" name="pt" checked={method === 'COD'} onChange={() => setMethod('COD')} />
                        {' '}Thanh toán khi nhận hàng (COD)
                    </label>
                    <label className={`pay ${method === 'VNPAY' ? 'on' : ''}`}>
                        <input type="radio" name="pt" checked={method === 'VNPAY'} onChange={() => setMethod('VNPAY')} />
                        {' '}Thanh toán qua VNPay
                        <small className="muted" style={{ display: 'block', marginLeft: 22 }}>
                            Thẻ ATM / QR ngân hàng. Bạn cần thanh toán trong vòng 5 phút, quá thời gian này đơn hàng sẽ tự động bị hủy.
                        </small>
                    </label>
                </div>

                <aside className="summary">
                    <h2>Đơn hàng</h2>
                    {items.map(({ id, soLuong, d }) => d && (
                        <div className="mini" key={id}>
                            <div className="cthumb sm"><ProductImage src={imgUrl(d.anhUrl)} color={d.mau?.hex} alt="" /></div>
                            <div>
                                <div>{d.tenSanPham ?? 'Sản phẩm không còn bán'}</div>
                                <div className="muted" style={{ overflowWrap: 'anywhere' }}>Mã sản phẩm chi tiết: {d.maAoChiTiet || '—'}</div>
                                {d.khaDung && <small className="muted">{d.mau.ten} / {d.size} × {soLuong}</small>}
                                {d.khaDung && d.tonKho < soLuong && <div className="warn">{d.tonKho === 0 ? 'Đã hết hàng' : `Chỉ còn ${d.tonKho}`}</div>}
                            </div>
                            <span>{d.khaDung ? vnd(d.giaBan * soLuong) : ''}</span>
                        </div>
                    ))}

                    <div className="code-row">
                        <input placeholder="Mã giảm giá" value={codeInput} onChange={e => setCodeInput(e.target.value)} maxLength={20}
                               disabled={!!applied} />
                        {applied
                            ? <button type="button" className="btn ghost" onClick={removeCode}>Bỏ mã</button>
                            : <button type="button" className="btn ghost" onClick={applyCode} disabled={!codeInput.trim()}>Áp dụng</button>}
                    </div>
                    {codeMsg && <p className="warn">{codeMsg}</p>}
                    {quote?.maGiamGia && <p className="ok">Đã áp dụng mã {quote.maGiamGia}</p>}

                    {quote && (
                        <>
                            <div className="srow"><span>Tạm tính</span><span>{vnd(quote.tienTruocGiam)}</span></div>
                            {quote.tienGiam > 0 && <div className="srow"><span>Giảm giá</span><span>− {vnd(quote.tienGiam)}</span></div>}
                            <div className="srow">
                                <span>
                                    Phí vận chuyển
                                    {quote.khoangCachKm != null && <small className="muted"> (≈ {quote.khoangCachKm.toLocaleString('vi-VN')} km)</small>}
                                </span>
                                <span>{quote.phiGiaoHang > 0 ? vnd(quote.phiGiaoHang) : 'Miễn phí'}</span>
                            </div>
                            {pending && <small className="muted" style={{ display: 'block', margin: '-4px 0 8px' }}>Đang tính phí vận chuyển...</small>}
                            {!pending && quote.phiTamTinh && quote.phiGiaoHang > 0 && (
                                <small className="muted" style={{ display: 'block', margin: '-4px 0 8px' }}>
                                    {form.tinhThanhPho && form.xaPhuong
                                        ? 'Chưa xác định được khoảng cách, tạm áp dụng phí cố định.'
                                        : 'Chọn Tỉnh/Thành phố và Phường/Xã để tính phí theo khoảng cách.'}
                                </small>
                            )}
                            <div className="srow total"><span>Tổng cộng</span><span>{vnd(quote.tongTien)}</span></div>
                        </>
                    )}

                    {quoteError && (
                        <p role="alert" className="warn">
                            {quoteError}{' '}
                            <button type="button" className="link" onClick={() => setRetry(n => n + 1)}>Tính lại</button>
                        </p>
                    )}
                    {error && <p role="alert" className="warn">{error}</p>}
                    {notices.length > 0 && <p className="warn">Số lượng trong giỏ vừa thay đổi theo tồn kho. Vui lòng đọc thông báo phía trên và bấm “Đã hiểu” trước khi đặt hàng.</p>}
                    <button type="submit" className="btn full" disabled={busy || !ready}>
                        {busy ? 'Đang đặt hàng...' : method === 'VNPAY' ? 'Đặt hàng và thanh toán' : 'Đặt hàng'}
                    </button>
                    <p style={{ marginTop: 14 }}><Link to="/gio-hang" className="link">Quay lại giỏ hàng</Link></p>
                </aside>
            </form>
            <Modal
                open={!!review}
                title="Xác nhận đơn hàng"
                centered
                okText="Xác nhận đặt hàng"
                cancelText="Quay lại"
                confirmLoading={busy}
                cancelButtonProps={{ disabled: busy }}
                closable={!busy}
                keyboard={!busy}
                onCancel={() => !submitting.current && setReview(null)}
                onOk={confirmOrder}
                destroyOnHidden
            >
                {review && <OrderReview {...review} />}
            </Modal>
        </div>
    )
}

function OrderReview({ body, items, quote }) {
    const vnpay = body.phuongThuc === 'VNPAY'
    return (
        <div className="order-review">
            <div className="review-address">
                <strong>{body.tenNguoiNhan} · {body.sdtNguoiNhan}</strong>
                <div>{[body.duong, body.xaPhuong, body.quanHuyen, body.tinhThanhPho].filter(Boolean).join(', ')}</div>
            </div>
            <ul>
                {items.map(({ id, soLuong, d }) => (
                    <li key={id}>
                        <div>
                            <strong>{d.tenSanPham}</strong> · {d.mau?.ten} / {d.size}
                            <div className="review-detail">Mã sản phẩm chi tiết: {d.maAoChiTiet || '—'}</div>
                        </div>
                        <strong>× {soLuong}</strong>
                    </li>
                ))}
            </ul>
            <div className="review-row"><span>Tạm tính</span><span>{vnd(quote.tienTruocGiam)}</span></div>
            <div className="review-row">
                <span>Phí vận chuyển</span>
                <span>{quote.phiGiaoHang > 0 ? vnd(quote.phiGiaoHang) : 'Miễn phí'}</span>
            </div>
            {quote.tienGiam > 0 && (
                <div className="review-row"><span>Giảm giá {quote.maGiamGia}</span><span>− {vnd(quote.tienGiam)}</span></div>
            )}
            <div className="review-row review-total">
                <span>Tổng thanh toán</span><span>{vnd(quote.tongTien)}</span>
            </div>
            <div className="review-detail">
                {vnpay ? 'Sau khi xác nhận, bạn sẽ được chuyển đến VNPay để thanh toán trong 5 phút.'
                    : 'Bạn sẽ thanh toán khi nhận hàng (COD).'}
            </div>
        </div>
    )
}

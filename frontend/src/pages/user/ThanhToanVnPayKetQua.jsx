import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import api from '../../api/axios'
import { vnd } from '../../data/products'

const REDIRECT_MS = 3000      // sau khi báo đơn bị hủy, tự về trang chủ
const RECHECK_MS = 2000       // hết giờ mà server chưa xóa đơn thì hỏi lại mỗi 2 giây

const mmss = s => `${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`

// Trang VNPay đưa khách quay về sau khi thanh toán (xem app.vnpay.return-url ở backend)
export default function ThanhToanVnPayKetQua() {
    const { search } = useLocation()
    const navigate = useNavigate()
    const [kq, setKq] = useState(null)
    const [error, setError] = useState('')
    const [left, setLeft] = useState(0)
    const [busy, setBusy] = useState(false)
    const [payErr, setPayErr] = useState('')
    const started = useRef(false)

    // Gửi nguyên các tham số vnp_* cho backend kiểm tra chữ ký và ghi nhận kết quả
    const load = useCallback(async () => {
        try {
            const { data } = await api.get(`/public/thanh-toan/vnpay-return${search}`)
            setKq(data)
            setLeft(data.conLaiGiay ?? 0)
            setError('')
        } catch (e) {
            setError(e.response?.data?.message ?? 'Không kiểm tra được kết quả thanh toán')
        }
    }, [search])

    useEffect(() => {
        if (started.current) return
        started.current = true
        load()
    }, [load])

    const thanhCong = !!kq?.thanhCong
    const daHuy = !!kq?.daHuy
    const choThanhToan = !!kq && !thanhCong && !daHuy
    const conGio = left > 0

    // Thanh toán thành công -> trang đặt hàng thành công
    useEffect(() => {
        if (!thanhCong) return
        navigate(`/dat-hang-thanh-cong/${kq.maHoaDon}`, {
            replace: true,
            state: { tongTien: kq.soTien, daThanhToan: true, kenh: 'VNPay' },
        })
    }, [thanhCong, kq, navigate])

    // Đơn đã bị hủy (quá 5 phút chưa thanh toán) -> tự về trang chủ
    useEffect(() => {
        if (!daHuy) return
        const t = setTimeout(() => navigate('/', { replace: true }), REDIRECT_MS)
        return () => clearTimeout(t)
    }, [daHuy, navigate])

    // Đồng hồ đếm ngược thời gian còn lại để thanh toán lại
    useEffect(() => {
        if (!choThanhToan || !conGio) return
        const t = setInterval(() => setLeft(x => Math.max(0, x - 1)), 1000)
        return () => clearInterval(t)
    }, [choThanhToan, conGio])

    // Hết giờ: hỏi lại server cho tới khi đơn bị xóa (server là nơi quyết định hủy đơn)
    useEffect(() => {
        if (!choThanhToan || conGio) return
        const t = setInterval(load, RECHECK_MS)
        return () => clearInterval(t)
    }, [choThanhToan, conGio, load])

    const thanhToanLai = async () => {
        setBusy(true)
        setPayErr('')
        try {
            const { data } = await api.post(`/user/thanh-toan/${kq.maHoaDon}/vnpay`)
            window.location.href = data.paymentUrl
        } catch (e) {
            setPayErr(e.response?.data?.message ?? 'Không tạo được liên kết thanh toán')
            setBusy(false)
            load()
        }
    }

    if (error && !kq) {
        return (
            <div className="wrap">
                <p className="err">{error}</p>
                <Link to="/" className="btn">Về trang chủ</Link>
            </div>
        )
    }
    if (!kq) return <div className="wrap"><p className="muted">Đang kiểm tra kết quả thanh toán...</p></div>
    if (thanhCong) return <div className="wrap"><p className="muted">Thanh toán thành công, đang chuyển trang...</p></div>

    if (daHuy) {
        return (
            <div className="wrap">
                <h1 className="page-title">Đơn hàng đã bị hủy</h1>
                <div className="cancelled">
                    {kq.maHoaDon ? `Đơn hàng ${kq.maHoaDon} ` : 'Đơn hàng '}đã bị hủy vì quá 5 phút chưa thanh toán.
                    Sản phẩm đã được trả lại kho. Đang chuyển về trang chủ...
                    <p style={{ margin: '12px 0 0' }}><Link to="/" className="btn">Về trang chủ ngay</Link></p>
                </div>
            </div>
        )
    }

    return (
        <div className="wrap">
            <h1 className="page-title">Thanh toán chưa hoàn tất</h1>
            <p className="err">{kq.thongBao}</p>
            {kq.soTien > 0 && <p>Đơn hàng <b>{kq.maHoaDon}</b> – số tiền <b>{vnd(kq.soTien)}</b></p>}
            <p className="muted">
                {left > 0
                    ? <>Bạn còn <b>{mmss(left)}</b> để thanh toán. Hết thời gian đơn hàng sẽ tự động bị hủy.</>
                    : 'Đã hết thời gian thanh toán, đang hủy đơn hàng...'}
            </p>
            {payErr && <p className="err">{payErr}</p>}
            <p style={{ marginTop: 16, display: 'flex', gap: 10 }}>
                <button type="button" className="btn" onClick={thanhToanLai} disabled={busy || left <= 0}>
                    {busy ? 'Đang chuyển sang VNPay...' : 'Thanh toán lại'}
                </button>
                <Link to="/" className="btn ghost">Về trang chủ</Link>
            </p>
        </div>
    )
}

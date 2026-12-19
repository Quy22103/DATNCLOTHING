import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { App } from 'antd'
import api from '../../api/axios'
import { vnd } from '../../data/products'

const POLL_MS = 2000

const mmss = s => `${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`

export default function ThanhToanQR() {
    const { ma } = useParams()
    const navigate = useNavigate()
    const { message } = App.useApp()
    const [d, setD] = useState(null)
    const [error, setError] = useState('')
    const [left, setLeft] = useState(0)
    const done = useRef(false)

    const load = useCallback(async () => {
        try {
            const { data } = await api.get(`/user/thanh-toan/${ma}`)
            setD(data)
            setLeft(data.conLaiGiay)
            setError('')
            if (data.daThanhToan && !done.current) {
                done.current = true
                navigate(`/dat-hang-thanh-cong/${ma}`, { replace: true, state: { tongTien: data.soTien, daThanhToan: true, giaLap: data.choPhepGiaLap } })
            }
            return data
        } catch (e) {
            setError(e.response?.data?.message ?? 'Không tải được thông tin thanh toán')
        }
    }, [ma, navigate])

    useEffect(() => { load() }, [load])

    // Hỏi server mỗi vài giây xem tiền đã về chưa
    useEffect(() => {
        if (!d || d.daThanhToan || d.daHuy) return
        const t = setInterval(load, POLL_MS)
        return () => clearInterval(t)
    }, [d?.daThanhToan, d?.daHuy, load])

    // Đồng hồ đếm ngược chạy ở trình duyệt, mỗi lần hỏi server sẽ được chỉnh lại cho đúng
    useEffect(() => {
        if (!d || d.daThanhToan || d.daHuy) return
        const t = setInterval(() => setLeft(x => Math.max(0, x - 1)), 1000)
        return () => clearInterval(t)
    }, [d?.daThanhToan, d?.daHuy])

    const copy = async (text, label) => {
        try {
            await navigator.clipboard.writeText(text)
            message.success(`Đã sao chép ${label}`)
        } catch {
            message.error('Không sao chép được, vui lòng nhập tay')
        }
    }

    if (error && !d) {
        return (
            <div className="wrap">
                <p className="err">{error}</p>
                <Link to="/tai-khoan/don-hang" className="link">Xem đơn hàng của tôi</Link>
            </div>
        )
    }
    if (!d) return <div className="wrap"><p className="muted">Đang tải...</p></div>

    const expired = d.daHuy || (!d.daThanhToan && left === 0)

    return (
        <div className="wrap">
            <h1 className="page-title">Thanh toán bằng mã QR{d.choPhepGiaLap && <small style={{ fontSize: 12, fontWeight: 400, marginLeft: 12, color: '#666', letterSpacing: 0 }}>Kiểm thử</small>}</h1>

            {expired ? (
                <div className="cancelled">
                    {d.daHuy
                        ? `Đơn hàng ${d.maHoaDon} đã bị hủy.${d.choPhepGiaLap ? '' : ' Nếu bạn đã chuyển tiền, vui lòng liên hệ cửa hàng để được kiểm tra hoàn tiền.'}`
                        : 'Đã hết thời gian thanh toán. Vui lòng không chuyển tiền. Hệ thống đang kiểm tra trạng thái đơn hàng...'}
                    <p style={{ margin: '12px 0 0' }}><Link to="/san-pham" className="btn">Tiếp tục mua sắm</Link></p>
                    <p><Link to={`/tai-khoan/don-hang/${d.maHoaDon}`} className="link">Xem đơn hàng</Link></p>
                </div>
            ) : (
                <div className="qr-grid">
                    <div className="qr-box">
                        {d.choPhepGiaLap && <p style={{ fontSize: 20, fontWeight: 600, letterSpacing: 3, margin: '0 0 10px' }}>POLO HOUSE</p>}
                        <img src={d.qrUrl} alt={`Mã QR thanh toán đơn ${d.maHoaDon}`} width="300" height="300" />
                        {!d.choPhepGiaLap && <p className="muted">Mở ứng dụng ngân hàng, chọn quét mã QR</p>}
                        <p className="qr-timer">Mã hết hạn sau <b>{mmss(left)}</b></p>
                        <p className="muted qr-wait">{d.choPhepGiaLap ? "Đang chờ thanh toán... trang sẽ tự động cập nhật khi xác nhận thành công." : "Đang chờ thanh toán... trang sẽ tự cập nhật khi nhận được tiền."}</p>
                    </div>

                    <div className="summary">
                        {d.choPhepGiaLap ? (
                            <>
                                <h2>Thông tin thanh toán</h2>
                                <div className="srow"><span>Đơn vị bán hàng</span><b>POLO HOUSE</b></div>
                                <div className="srow"><span>Phương thức thanh toán</span><b>Quét mã QR</b></div>
                                <div className="srow"><span>Mã đơn hàng</span><b>{d.maHoaDon}</b></div>
                                <div className="srow total"><span>Số tiền</span><b>{vnd(d.soTien)}</b></div>
                                <div className="srow">
                                    <span>Nội dung</span>
                                    <span><b>{d.noiDung || d.maHoaDon}</b> <button type="button" className="qr-copy" onClick={() => copy(d.noiDung || d.maHoaDon, 'nội dung')}>Sao chép</button></span>
                                </div>
                                <div className="srow"><span>Trạng thái</span><b style={{ color: '#a14a06' }}>Chờ thanh toán</b></div>
                            </>
                        ) : (
                            <>
                                <h2>Thông tin chuyển khoản</h2>
                                <div className="srow"><span>Ngân hàng</span><b>{d.nganHang}</b></div>
                                <div className="srow"><span>Chủ tài khoản</span><b>{d.chuTaiKhoan}</b></div>
                                <div className="srow">
                                    <span>Số tài khoản</span>
                                    <span><b>{d.soTaiKhoan}</b> <button type="button" className="qr-copy" onClick={() => copy(d.soTaiKhoan, 'số tài khoản')}>Sao chép</button></span>
                                </div>
                                <div className="srow total">
                                    <span>Số tiền</span>
                                    <span>{vnd(d.soTien)} <button type="button" className="qr-copy" onClick={() => copy(String(d.soTien), 'số tiền')}>Sao chép</button></span>
                                </div>
                                <div className="srow">
                                    <span>Nội dung</span>
                                    <span><b>{d.noiDung}</b> <button type="button" className="qr-copy" onClick={() => copy(d.noiDung, 'nội dung')}>Sao chép</button></span>
                                </div>
                                <p className="warn">Vui lòng giữ nguyên số tiền và nội dung chuyển khoản để đơn được xác nhận tự động.</p>

                            </>
                        )}
                        <p style={{ marginTop: 14 }}>
                            <Link to={`/tai-khoan/don-hang/${d.maHoaDon}`} className="link">Xem đơn hàng</Link>
                        </p>
                    </div>
                </div>
            )}
        </div>
    )
}
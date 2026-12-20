import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { App, Input, Modal, Radio } from 'antd'
import dayjs from 'dayjs'
import api from '../../api/axios'
import { imgUrl, vnd } from '../../data/products'
import ProductImage from '../../components/user/ProductImage'
import { STATUS_COLOR } from './DonHangCuaToi'

const STEPS = ['Chờ xác nhận', 'Đã xác nhận', 'Đang giao hàng', 'Đã hoàn thành']

const OTHER = 'Khác'
const REASON_LIMIT = 180

function HuyDonHang({ order, refresh }) {
    const { message } = App.useApp()
    const [open, setOpen] = useState(false)
    const [choice, setChoice] = useState('')
    const [custom, setCustom] = useState('')
    const [saving, setSaving] = useState(false)
    const isOther = choice === OTHER
    const valid = !!choice && (!isOther || (custom.trim().length > 0 && custom.length <= REASON_LIMIT))

    const close = () => {
        setOpen(false)
        setChoice('')
        setCustom('')
    }

    const submit = async () => {
        if (!valid || saving) return
        setSaving(true)
        try {
            await api.post(`/user/don-hang/${order.maHoaDon}/huy`, {
                lyDo: choice,
                lyDoKhac: isOther ? custom.trim() : null,
            })
            close()
            message.success('Đã hủy đơn hàng')
        } catch (e) {
            message.error(e.response?.data?.message ?? 'Không hủy được đơn hàng')
        } finally {
            setSaving(false)
            refresh()
        }
    }

    return (
        <>
            <button className="btn ghost" onClick={() => setOpen(true)}>Hủy đơn</button>
            <Modal
                open={open}
                title={`Hủy đơn hàng ${order.maHoaDon}`}
                okText="Xác nhận hủy đơn"
                cancelText="Giữ đơn"
                okButtonProps={{ danger: true, disabled: !valid }}
                cancelButtonProps={{ disabled: saving }}
                confirmLoading={saving}
                closable={!saving}
                keyboard={!saving}
                onCancel={() => !saving && close()}
                onOk={submit}
                destroyOnHidden
            >
                <p>Thao tác này không thể hoàn tác. Mã giảm giá đã dùng sẽ được hoàn lại.
                    {order.trangThaiThanhToan === 'Đã thanh toán' && ' Nếu đã thanh toán qua VNPay, vui lòng liên hệ cửa hàng để được hoàn tiền.'}
                </p>
                <div id="cancel-reason-label" style={{ fontWeight: 600, marginBottom: 10 }}>
                    Chọn lý do hủy đơn <span style={{ color: '#cf1322' }}>*</span>
                </div>
                <Radio.Group
                    aria-labelledby="cancel-reason-label"
                    aria-required="true"
                    value={choice}
                    disabled={saving}
                    onChange={e => setChoice(e.target.value)}
                    style={{ display: 'flex', flexDirection: 'column', gap: 10 }}
                >
                    {[...(order.lyDoHuy ?? []), OTHER].map(reason => (
                        <Radio key={reason} value={reason}>{reason}</Radio>
                    ))}
                </Radio.Group>
                {isOther && (
                    <Input.TextArea
                        aria-label="Lý do khác"
                        autoFocus
                        required
                        rows={3}
                        showCount
                        maxLength={REASON_LIMIT}
                        disabled={saving}
                        value={custom}
                        onChange={e => setCustom(e.target.value)}
                        placeholder="Nhập lý do hủy đơn của bạn"
                        style={{ marginTop: 10 }}
                    />
                )}
                <p style={{ marginTop: isOther ? 26 : 16, fontSize: 13, color: '#666' }}>
                    Cửa hàng sẽ thấy lý do bạn chọn trong chi tiết đơn hàng.
                </p>
            </Modal>
        </>
    )
}

export default function ChiTietDonHang() {
    const { ma } = useParams()
    const { message } = App.useApp()
    const [d, setD] = useState(null)
    const [error, setError] = useState('')
    const [tick, setTick] = useState(0)

    useEffect(() => {
        let ignore = false
        api.get(`/user/don-hang/${ma}`)
            .then(({ data }) => { if (!ignore) { setD(data); setError('') } })
            .catch(e => { if (!ignore) setError(e.response?.data?.message ?? 'Không tải được đơn hàng') })
        return () => { ignore = true }
    }, [ma, tick])

    const thanhToanVnPay = async () => {
        try {
            const { data } = await api.post(`/user/thanh-toan/${ma}/vnpay`)
            window.location.assign(data.paymentUrl)
        } catch (e) {
            message.error(e.response?.data?.message ?? 'Không mở được cổng thanh toán VNPay')
        }
    }

    if (error) {
        return (
            <div>
                <p className="err">{error}</p>
                <Link to="/tai-khoan/don-hang" className="link">Quay lại danh sách đơn hàng</Link>
            </div>
        )
    }
    if (!d) return <p className="muted">Đang tải...</p>

    const stepIndex = STEPS.indexOf(d.trangThai)

    return (
        <div>
            <p><Link to="/tai-khoan/don-hang" className="link">← Đơn hàng của tôi</Link></p>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 12, margin: '14px 0 20px' }}>
                <div>
                    <h2 className="sec" style={{ margin: 0 }}>Đơn hàng {d.maHoaDon}</h2>
                    <span className="muted">Đặt lúc {dayjs(d.ngayTao).format('DD/MM/YYYY HH:mm')}</span>
                </div>
                <div style={{ display: 'flex', gap: 10 }}>
                    {d.trangThaiThanhToan === 'Chờ thanh toán' && d.trangThai !== 'Đã hủy' && (
                        d.phuongThucThanhToan === 'Thanh toán VNPay'
                            ? <button className="btn" onClick={thanhToanVnPay}>Thanh toán qua VNPay</button>
                            : <Link to={`/thanh-toan-qr/${d.maHoaDon}`} className="btn">Thanh toán bằng mã QR</Link>
                    )}
                    {d.coTheHuy && <HuyDonHang key={d.maHoaDon} order={d} refresh={() => setTick(t => t + 1)} />}
                </div>
            </div>

            {d.trangThai === 'Đã hủy' ? (
                <div className="cancelled">
                    Đơn hàng đã bị hủy.
                    {d.trangThaiThanhToan === 'Cần hoàn tiền' && ' Vui lòng liên hệ cửa hàng để được hoàn tiền.'}
                </div>
            ) : (
                <div className="steps">
                    {STEPS.map((s, i) => (
                        <div key={s} className={`step ${i <= stepIndex ? 'done' : ''}`}>
                            <span className="dot">{i + 1}</span>{s}
                        </div>
                    ))}
                </div>
            )}

            <div className="cart-grid" style={{ marginTop: 24 }}>
                <div>
                    {d.dong.map((x, i) => (
                        <div className="crow" key={i}>
                            <Link to={`/san-pham/${x.idSanPham}?mau=${x.maMau}`} className="cthumb">
                                <ProductImage src={imgUrl(x.anhUrl)} color={x.hex} alt={x.tenSanPham} />
                            </Link>
                            <div>
                                <div>{x.tenSanPham}</div>
                                <div className="muted" style={{ overflowWrap: 'anywhere' }}>Mã sản phẩm chi tiết: {x.maAoChiTiet || '—'}</div>
                                <small className="muted">{x.tenMau} / {x.size}</small>
                                <div className="muted" style={{ marginTop: 6 }}>{vnd(x.donGia)} × {x.soLuong}</div>
                            </div>
                            <b>{vnd(x.thanhTien)}</b>
                        </div>
                    ))}

                    <h2 className="sec">Thông tin giao hàng</h2>
                    <p><b>{d.tenNguoiNhan}</b> · {d.sdtNguoiNhan}</p>
                    <p>{d.diaChiGiaoHang}</p>
                    {d.ghiChu && <p className="muted" style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>Ghi chú: {d.ghiChu}</p>}
                </div>

                <aside className="summary">
                    <h2>Thanh toán</h2>
                    <p style={{ margin: '0 0 12px' }}>
                        <span className={`badge ${STATUS_COLOR[d.trangThai] ?? ''}`}>{d.trangThai}</span>{' '}
                        <span className="muted">{d.trangThaiThanhToan}</span>
                    </p>
                    <div className="srow"><span>Tạm tính</span><span>{vnd(d.tienTruocGiam)}</span></div>
                    {d.tienGiam > 0 && <div className="srow"><span>Giảm giá {d.maGiamGia ? `(${d.maGiamGia})` : ''}</span><span>− {vnd(d.tienGiam)}</span></div>}
                    <div className="srow"><span>Phí vận chuyển</span><span>{d.phiGiaoHang > 0 ? vnd(d.phiGiaoHang) : 'Miễn phí'}</span></div>
                    <div className="srow total"><span>Tổng cộng</span><span>{vnd(d.tongTien)}</span></div>
                    <p className="muted">{d.phuongThucThanhToan}</p>
                </aside>
            </div>
        </div>
    )
}
import jsQR from 'jsqr'
import { useEffect, useRef, useState } from 'react'
import { Alert, Button, Card, Col, Divider, Input, InputNumber, Modal, Radio, Row, Select, Space, Table, Tabs, Tag, Typography, QRCode, message } from 'antd'
import { BarcodeOutlined, PlusOutlined, ReloadOutlined, ShoppingCartOutlined, DeleteOutlined, PrinterOutlined } from '@ant-design/icons'
import { useNavigate } from 'react-router-dom'
import api from '../../api/axios'
import { adminSession } from '../../auth/session'

const endpoint = '/admin/hoa-don/ban-hang-tai-quay'
const money = n => Number(n || 0).toLocaleString('vi-VN') + ' ₫'
const newDraft = () => ({ id: crypto.randomUUID().replaceAll('-', '').slice(0, 16), items: [], customer: null, voucher: null, method: 'Tiền mặt', received: null, transferRef: '', pending: null })
const errorText = e => e.response?.data?.message || 'Không kết nối được máy chủ hoặc giao dịch chưa được xác nhận.'
const imageUrl = s => !s ? undefined : /^https?:\/\//i.test(s) ? s : `http://localhost:8080${s.startsWith('/') ? '' : '/'}${s}`

// VietQR/NAPAS dynamic transfer QR. Configure the actual receiving account before use.
const tlv = (id, value) => id + String(value.length).padStart(2, '0') + value
const validBank = b => /^\d{6}$/.test(b.bin || '') && /^\d{1,19}$/.test(b.account || '')
const transferNote = id => `POS ${id.toUpperCase()}`
const makeTransferQR = (bank, total, note) => {
    if (!validBank(bank) || !Number.isSafeInteger(Number(total)) || Number(total) <= 0 || String(Number(total)).length > 13) return ''
    const beneficiary = tlv('00', bank.bin) + tlv('01', bank.account)
    const merchant = tlv('00', 'A000000727') + tlv('01', beneficiary) + tlv('02', 'QRIBFTTA')
    const payload = tlv('00','01') + tlv('01','12') + tlv('38',merchant) + tlv('53','704') + tlv('54',String(Number(total))) + tlv('58','VN') + tlv('62',tlv('08',note)) + '6304'
    let crc = 0xffff
    for (const char of payload) {
        crc ^= char.charCodeAt(0) << 8
        for (let i = 0; i < 8; i++) crc = ((crc & 0x8000) ? (crc << 1) ^ 0x1021 : crc << 1) & 0xffff
    }
    return payload + crc.toString(16).toUpperCase().padStart(4,'0')
}
const emptyBank = { bin: '', account: '', name: '' }

// Keep raw input until commit so an invalid quantity is never silently clamped.
function PosQuantity({ quantity, disabled, onCommit }) {
    const [raw, setRaw] = useState(String(quantity))
    useEffect(() => { setRaw(String(quantity)) }, [quantity])
    const commit = async () => {
        const n = Number(raw)
        if (!/^\d+$/.test(raw.trim()) || !Number.isSafeInteger(n) || n < 1) {
            message.warning('Vui lòng nhập số lượng nguyên lớn hơn 0')
            setRaw(String(quantity))
            return
        }
        if (n === quantity) return
        const result = onCommit(n)
        const ok = result && typeof result.then === 'function' ? await result : result
        if (!ok) setRaw(String(quantity))
    }
    return <Space.Compact>
        <Button size="small" disabled={disabled || quantity <= 1} onClick={() => onCommit(quantity - 1)}>−</Button>
        <Input size="small" style={{width:48,textAlign:'center'}} aria-label="Số lượng" inputMode="numeric" disabled={disabled} value={raw} onChange={e => setRaw(e.target.value)} onBlur={commit} onPressEnter={e => e.currentTarget.blur()}/>
        <Button size="small" disabled={disabled} onClick={() => onCommit(quantity + 1)}>+</Button>
    </Space.Compact>
}

export default function BanHangTaiQuay() {
    const navigate = useNavigate()
    const storageKey = `polo-pos-${adminSession.get()?.id ?? adminSession.get()?.name ?? 'staff'}`
    const [drafts, setDrafts] = useState(() => { try { const d = JSON.parse(sessionStorage.getItem(storageKey)); if (Array.isArray(d) && d.length) return d } catch { /* Ignore invalid saved drafts. */ } return [newDraft()] })
    const [active, setActive] = useState(drafts[0].id)
    const draft = drafts.find(d => d.id === active) || drafts[0]
    const [products, setProducts] = useState([]), [loading, setLoading] = useState(false)
    const [keyword, setKeyword] = useState(''), [category, setCategory] = useState(), [brand, setBrand] = useState(), [color, setColor] = useState(), [size, setSize] = useState()
    const [customers, setCustomers] = useState([]), [customerSearch, setCustomerSearch] = useState('')
    const [quote, setQuote] = useState(null), [quoteError, setQuoteError] = useState(''), [quoting, setQuoting] = useState(false)
    const [confirm, setConfirm] = useState(false), [busy, setBusy] = useState(false), [cartBusy, setCartBusy] = useState(false), [receipt, setReceipt] = useState(null)
    const busyRef = useRef(false)
    const [page, setPage] = useState(1)
    const [scanOpen, setScanOpen] = useState(false), [scanCode, setScanCode] = useState(''), [scanMatches, setScanMatches] = useState(null)
    const scanInput = useRef(null)
    const scanHandler = useRef(null)
    const scanRequest = useRef(0)
    const scanningRef = useRef(false)
    const [scanning, setScanning] = useState(false)
    const [cameraOn, setCameraOn] = useState(false), [cameraError, setCameraError] = useState('')
    const videoRef = useRef(null)
    const [bank, setBank] = useState(() => { try { return {...emptyBank, ...JSON.parse(localStorage.getItem('polo-pos-bank') || '{}')} } catch { return emptyBank } })
    const [bankOpen, setBankOpen] = useState(false), [bankEdit, setBankEdit] = useState(emptyBank)
    const resetFilters = () => { setKeyword(''); setCategory(undefined); setBrand(undefined); setColor(undefined); setSize(undefined); setPage(1); setScanCode(''); setScanMatches(null) }
    const reloadProducts = () => { resetFilters(); if (!draft.pending && !busy) patch({transferRef:''}); refresh() }
    useEffect(() => { setPage(1) }, [keyword, category, brand, color, size])
    const patch = (changes, id = draft.id) => setDrafts(old => old.map(d => d.id === id ? { ...d, ...changes } : d))
    const refresh = async () => { setLoading(true); try { setProducts((await api.get(`${endpoint}/san-pham`)).data) } catch(e) { message.error(errorText(e)) } finally { setLoading(false) } }
    useEffect(() => {
        let live = true
        const restore = async () => {
            setLoading(true)
            try {
                const [productRes, draftRes] = await Promise.all([
                    api.get(`${endpoint}/san-pham`),
                    api.get(`${endpoint}/phieu-cho`)
                ])
                if (!live) return
                const catalog = Array.isArray(productRes.data) ? productRes.data : []
                setProducts(catalog)
                let saved = []
                try { saved = JSON.parse(sessionStorage.getItem(storageKey) || '[]') } catch { saved = [] }
                const restored = (Array.isArray(draftRes.data) ? draftRes.data : []).map(serverDraft => {
                    const previous = saved.find(d => d.id === serverDraft.requestId) || {}
                    return {
                        ...newDraft(), ...previous, id: serverDraft.requestId,
                        items: (serverDraft.items || []).map(line => {
                            const product = catalog.find(p => p.id === line.id)
                            return product ? { ...product, qty: line.qty } : { id: line.id, ten: 'Sản phẩm không còn kinh doanh', mau: '', size: '', gia: 0, qty: line.qty }
                        }),
                        customer: serverDraft.customerId ? { id: serverDraft.customerId, ten: serverDraft.customerName, sdt: serverDraft.customerPhone } : null,
                        voucher: serverDraft.voucher || null, pending: null
                    }
                })
                const serverIds = new Set(restored.map(d => d.id))
                const emptyLocalDrafts = (Array.isArray(saved) ? saved : []).filter(d => !serverIds.has(d.id) && !(d.items || []).length && !d.pending)
                const combined = [...restored, ...emptyLocalDrafts].slice(0, 10)
                if (combined.length) { setDrafts(combined); setActive(combined[0].id) }
            } catch (e) {
                if (live) message.error(errorText(e))
            } finally { if (live) setLoading(false) }
        }
        restore()
        return () => { live = false }
    }, [])
    useEffect(() => { sessionStorage.setItem(storageKey, JSON.stringify(drafts)) }, [drafts, storageKey])
    useEffect(() => {
        let live = true
        const timer = setTimeout(async () => { if (customerSearch.trim().length < 2) { setCustomers([]); return } try { const res = await api.get(`${endpoint}/khach-hang`, { params: { keyword: customerSearch } }); if (live) setCustomers(res.data) } catch(e) { if(live) message.error(errorText(e)) } }, 250)
        return () => { live = false; clearTimeout(timer) }
    }, [customerSearch])
    const cartKey = JSON.stringify({ id: draft.id, items: draft.items, voucher: draft.voucher })
    useEffect(() => {
        let live = true; setQuote(null); setQuoteError(''); setQuoting(!!draft.items.length)
        if (!draft.items.length || draft.pending) { setQuoting(false); return }
        const t = setTimeout(async () => { try { const res = await api.post(`${endpoint}/bao-gia`, { items: draft.items.map(({id,qty})=>({id,qty})), voucher: draft.voucher, requestId: draft.id }); if(live) setQuote({...res.data, key: cartKey}) } catch(e) { if(live) setQuoteError(errorText(e)) } finally { if(live) setQuoting(false) } }, 180)
        return () => { live = false; clearTimeout(t) }
    }, [cartKey, draft.pending, products])
    const locked = busy || cartBusy || !!draft.pending
    const actualQuote = quote?.key === cartKey ? quote : null
    const changeQty = async (p, qty, catalog = products) => {
        if (locked || busyRef.current || !Number.isInteger(qty) || qty < 0) return false
        const current = catalog.find(x => x.id === p.id)
        const currentQty = draft.items.find(x => x.id === p.id)?.qty || 0
        const stockAvailableForThisDraft = Math.max(0, Number(current?.ton ?? 0)) + currentQty
        if (qty > stockAvailableForThisDraft) {
            message.warning(`Sản phẩm ${p.ten} (${p.mau} / ${p.size}) chỉ còn ${stockAvailableForThisDraft} sản phẩm có thể chọn cho hóa đơn này.`)
            return false
        }
        if (qty > 99) { message.warning('Mỗi biến thể tối đa 99 sản phẩm trong một hóa đơn'); return false }
        if (qty === currentQty) return true
        const items = draft.items.filter(x => x.id !== p.id)
        if (qty) {
            const at = draft.items.findIndex(x => x.id === p.id)
            items.splice(at < 0 ? items.length : at, 0, { ...p, qty })
        }
        busyRef.current = true
        setCartBusy(true)
        try {
            await api.put(`${endpoint}/phieu-cho/${draft.id}/gio-hang`, {
                items: items.map(({id, qty: count}) => ({id, qty: count})),
                customerId: draft.customer?.id ?? null,
                voucher: draft.voucher || null
            })
            if (items.length) patch({ items, voucher: draft.voucher, transferRef: '' })
            else {
                const resetDraft = newDraft()
                setDrafts(old => old.map(d => d.id === draft.id ? resetDraft : d))
                setActive(resetDraft.id)
            }
            await refresh()
            return true
        } catch (e) {
            message.error(errorText(e))
            return false
        } finally {
            busyRef.current = false
            setCartBusy(false)
        }
    }
    const persistDraftMeta = async changes => {
        if (locked || busyRef.current) return false
        const nextCustomer = Object.prototype.hasOwnProperty.call(changes, 'customer') ? changes.customer : draft.customer
        const nextVoucher = Object.prototype.hasOwnProperty.call(changes, 'voucher') ? changes.voucher : draft.voucher
        if (!draft.items.length) { patch(changes); return true }
        busyRef.current = true
        setCartBusy(true)
        try {
            await api.put(`${endpoint}/phieu-cho/${draft.id}/gio-hang`, {
                items: draft.items.map(({id, qty}) => ({id, qty})),
                customerId: nextCustomer?.id ?? null,
                voucher: nextVoucher || null
            })
            patch(changes)
            return true
        } catch (e) {
            message.error(errorText(e))
            return false
        } finally {
            busyRef.current = false
            setCartBusy(false)
        }
    }
    const confirmRemoveItem = p => {
        if (locked || busyRef.current) return
        Modal.confirm({
            title: 'Xác nhận xóa sản phẩm',
            content: <div><p>Bạn có chắc chắn muốn xóa sản phẩm này khỏi giỏ hàng?</p><p><b>{p.ten}</b> ({p.mau} / {p.size})</p><p>Số lượng: {p.qty}</p><p>Số lượng đã giữ sẽ được hoàn lại kho.</p></div>,
            okText: 'Xóa sản phẩm', cancelText: 'Hủy', okButtonProps: { danger: true },
            onOk: async () => { if (await changeQty(p, 0)) message.success('Đã xóa sản phẩm và hoàn lại tồn kho') }
        })
    }
    const add = (p, catalog = products) => changeQty(p, (draft.items.find(x=>x.id===p.id)?.qty || 0)+1, catalog)
    const normalizeCode = value => String(value ?? '').trim().toLowerCase()
    const closeScan = () => { scanRequest.current++; scanningRef.current=false; setScanning(false); setCameraOn(false); setScanOpen(false) }
    const scan = async (raw = scanCode) => {
        if (locked || scanningRef.current) return
        const code = normalizeCode(raw)
        if (!code) return message.warning('Hãy quét hoặc nhập mã sản phẩm')
        scanningRef.current=true; setScanning(true); setCameraOn(false); setScanMatches(null)
        const request = ++scanRequest.current
        try {
            const {data:catalog} = await api.get(`${endpoint}/san-pham`)
            if (request !== scanRequest.current) return
            if (!Array.isArray(catalog)) throw new Error('Dữ liệu sản phẩm không hợp lệ')
            setProducts(catalog)
            const qr = /^polo:var:([1-9]\d*)$/.exec(code)
            const variants = qr ? catalog.filter(p => String(p.id) === qr[1]) : catalog.filter(p => normalizeCode(p.ma) === code)
            const matches = qr || variants.length || code.startsWith('polo:var:') ? variants : catalog.filter(p => normalizeCode(p.maSP) === code)
            resetFilters(); setScanMatches(matches); setScanCode(String(raw).trim())
            // The encoded ID is never a search keyword; use the actual product detail code for display.
            setKeyword(qr && matches.length === 1 ? String(matches[0].ma || matches[0].maSP || '') : qr ? '' : String(raw).trim())
            if (!matches.length) { message.warning('Không tìm thấy biến thể đang kinh doanh hoặc mã không hợp lệ'); return }
            if (variants.length > 1) { message.warning('Mã sản phẩm chi tiết trùng, vui lòng chọn đúng biến thể hoặc quét QR riêng của biến thể'); return }
            if (variants.length === 1) {
                const p = variants[0]
                if (Number(p.ton) <= 0) { message.warning(`Sản phẩm ${p.ten} (${p.mau} / ${p.size}) đã hết tồn kho`); return }
                // Modal blocks other cart edits; close after adding exactly one unit.
                if (await add(p,catalog)) { message.success(`Đã thêm ${p.ten} (${p.mau} / ${p.size}) và giữ hàng trong kho`); closeScan() }
            }
        } catch(e) { if(request === scanRequest.current) message.error(e.response?.data?.message || 'Không tải được dữ liệu sản phẩm để quét mã') }
        finally { if(request === scanRequest.current) { scanningRef.current=false; setScanning(false) } }
    }
    scanHandler.current = scan
    const openScan = () => { setScanCode(''); setScanMatches(null); setCameraError(''); setScanOpen(true) }
    useEffect(() => {
        if (!scanOpen || !cameraOn || locked) return
        let stopped = false, stream, frame, lastScan = 0
        const video = videoRef.current
        const stopStream = () => {
            stream?.getTracks().forEach(track => track.stop())
            if (video && video.srcObject === stream) video.srcObject = null
        }
        const fail = e => {
            stopStream()
            if (stopped) return
            const errors = {
                NotAllowedError: 'Chưa được cấp quyền camera. Hãy cho phép Camera trong cài đặt trang web rồi mở lại.',
                NotFoundError: 'Không tìm thấy camera. Hãy kiểm tra webcam của máy.',
                NotReadableError: 'Không truy cập được camera. Hãy đóng ứng dụng khác đang sử dụng camera.',
                OverconstrainedError: 'Camera không hỗ trợ cấu hình yêu cầu.'
            }
            setCameraError(errors[e.name] || e.message || 'Không mở được camera')
            setCameraOn(false)
        }
        const start = async () => {
            try {
                if (!window.isSecureContext) throw new Error('Camera yêu cầu HTTPS hoặc http://localhost. Không sử dụng địa chỉ IP qua HTTP.')
                if (!navigator.mediaDevices?.getUserMedia) throw new Error('Trình duyệt không cung cấp quyền truy cập camera.')
                if (!video) throw new Error('Không tìm thấy vùng hiển thị camera.')
                const canvas = document.createElement('canvas')
                const ctx = canvas.getContext('2d', {willReadFrequently:true})
                if (!ctx) throw new Error('Không khởi tạo được bộ đọc QR.')
                // Native decoding is optional, for other barcode formats on supported browsers.
                let detector = null
                if (window.BarcodeDetector) {
                    try {
                        const supported = await window.BarcodeDetector.getSupportedFormats()
                        const formats = ['code_128','code_39','ean_13','ean_8','upc_a','upc_e','data_matrix'].filter(f => supported.includes(f))
                        if (formats.length) detector = new window.BarcodeDetector({formats})
                    } catch { /* QR decoding still works through jsQR. */ }
                }
                if (stopped) return
                stream = await navigator.mediaDevices.getUserMedia({video:{facingMode:{ideal:'environment'},width:{ideal:1280},height:{ideal:720}},audio:false})
                if (stopped) { stopStream(); return }
                video.srcObject = stream
                await video.play()
                if (stopped) { stopStream(); return }
                const tick = async now => {
                    if (stopped) return
                    try {
                        if (video.readyState >= 2 && video.videoWidth && now-lastScan >= 150) {
                            lastScan = now
                            const scale = Math.min(1, 960 / Math.max(video.videoWidth, video.videoHeight))
                            canvas.width = Math.max(1, Math.round(video.videoWidth*scale))
                            canvas.height = Math.max(1, Math.round(video.videoHeight*scale))
                            ctx.drawImage(video,0,0,canvas.width,canvas.height)
                            const pixels = ctx.getImageData(0,0,canvas.width,canvas.height)
                            const qr = jsQR(pixels.data,pixels.width,pixels.height,{inversionAttempts:'attemptBoth'})
                            let code = qr?.data
                            if (!code && detector) {
                                try { code = (await detector.detect(video))[0]?.rawValue }
                                catch { detector = null }
                            }
                            if (stopped) return
                            if (code) {
                                stopped = true
                                stopStream()
                                setCameraOn(false)
                                scanHandler.current?.(code)
                                return
                            }
                        }
                    } catch(e) { fail(e); return }
                    if (!stopped) frame = requestAnimationFrame(tick)
                }
                frame = requestAnimationFrame(tick)
            } catch(e) { fail(e) }
        }
        void start()
        return () => { stopped=true; cancelAnimationFrame(frame); stopStream() }
    }, [scanOpen, cameraOn, locked])
    const qrTotal = draft.pending?.expectedTotal ?? actualQuote?.total
    const qrValue = draft.method === 'Chuyển khoản' ? makeTransferQR(bank, qrTotal, transferNote(draft.id)) : ''
    const saveBank = () => {
        const b = {bin:bankEdit.bin.trim(),account:bankEdit.account.trim(),name:bankEdit.name.trim()}
        if (!validBank(b)) return message.error('Nhập BIN ngân hàng 6 chữ số và số tài khoản hợp lệ')
        localStorage.setItem('polo-pos-bank',JSON.stringify(b)); setBank(b); setBankOpen(false); patch({transferRef:''}); message.success('Đã lưu tài khoản nhận tiền trên trình duyệt này')
    }
    const removeDraft = id => {
        if (busy || cartBusy || busyRef.current) return
        const d = drafts.find(x=>x.id===id)
        if (d?.pending) { message.warning('Cần xác nhận lại giao dịch đang chờ phản hồi'); return }
        Modal.confirm({
            title:'Hủy hóa đơn chờ?',
            content:'Hệ thống sẽ hủy hóa đơn chờ và hoàn lại toàn bộ số lượng sản phẩm đã giữ vào kho.',
            okText:'Hủy hóa đơn', cancelText:'Quay lại', okButtonProps:{danger:true},
            onOk: async () => {
                if (busyRef.current) return
                busyRef.current = true
                setCartBusy(true)
                try {
                    await api.delete(`${endpoint}/phieu-cho/${id}`)
                    const next=drafts.filter(x=>x.id!==id)
                    if(!next.length) next.push(newDraft())
                    setDrafts(next)
                    if(active===id) setActive(next[0].id)
                    await refresh()
                    message.success('Đã hủy hóa đơn và hoàn lại tồn kho')
                } catch(e) { message.error(errorText(e)) }
                finally { busyRef.current = false; setCartBusy(false) }
            }
        })
    }
    const addDraft = () => { if(busy || cartBusy || busyRef.current) return; if(drafts.length>=10) return message.warning('Tối đa 10 hóa đơn chờ'); const d=newDraft(); setDrafts(old=>[...old,d]); setActive(d.id) }
    // POS chỉ hiển thị biến thể còn hàng; dữ liệu gốc vẫn giữ trong state để
    // khôi phục chi tiết các mặt hàng đã được giữ trong hóa đơn chờ.
    // ID biến thể được sinh tự tăng, nên ID mới hơn được đưa lên đầu danh sách.
    const filtered = products
        .filter(p => Number(p.ton ?? 0) > 0
            && [p.ten, p.ma, p.maSP].some(s => String(s || '').toLowerCase().includes(keyword.toLowerCase().trim()))
            && (!category || p.danhMuc === category)
            && (!brand || p.thuongHieu === brand)
            && (!color || p.mau === color)
            && (!size || p.size === size))
        .sort((a, b) => Number(b.id ?? 0) - Number(a.id ?? 0))
    const opts = k => [...new Set(products.map(p=>p[k]).filter(Boolean))].sort().map(value=>({value,label:value}))
    const canPay = actualQuote && !quoting && (draft.method==='Tiền mặt' ? draft.received != null && draft.received>=actualQuote.total : !!qrValue && draft.transferRef.trim().length>0)
    const submit = async () => {
        if(busyRef.current || (!draft.pending && !canPay)) return
        busyRef.current=true; setBusy(true)
        const request = draft.pending || { items:draft.items.map(({id,qty})=>({id,qty})),customerId:draft.customer?.id ?? null,voucher:draft.voucher,method:draft.method,received:draft.received,expectedTotal:actualQuote.total,requestId:draft.id,transferRef:draft.transferRef }
        patch({pending:request}); sessionStorage.setItem(storageKey, JSON.stringify(drafts.map(d=>d.id===draft.id?{...d,pending:request}:d)))
        try {
            const res = await api.post(`${endpoint}/thanh-toan`,request)
            const info = (await api.get(`/admin/hoa-don/${res.data.id}`).catch(()=>({data:null}))).data
            setReceipt({...res.data, detail:info}); setConfirm(false)
            const next=drafts.filter(d=>d.id!==draft.id); if(!next.length) next.push(newDraft()); setDrafts(next); setActive(next[0].id); refresh(); message.success('Thanh toán thành công')
        } catch(e) {
            if(e.response?.status===400) { patch({pending:null}); setConfirm(false); refresh() }
            message.error(errorText(e))
        } finally { busyRef.current=false; setBusy(false) }
    }
    const printReceipt = () => {
        if(!receipt?.detail) return message.warning('Chưa tải được chi tiết, vui lòng mở Quản lý hóa đơn')
        const w=window.open('','_blank','width=420,height=650'); if(!w) return message.warning('Trình duyệt đang chặn cửa sổ in')
        const doc=w.document; doc.title='Hóa đơn '+receipt.code
        const line=(s,tag='p')=>{const el=doc.createElement(tag);el.textContent=s;doc.body.appendChild(el)}
        line('POLO HOUSE','h2'); line('HÓA ĐƠN BÁN HÀNG','h3'); line(receipt.code); line(receipt.detail.tenKhachHang||'Khách lẻ');
        for(const p of receipt.detail.chiTietList||[]) line(`${p.tenAo} (Mã sản phẩm chi tiết: ${p.maAoChiTiet || "—"}) × ${p.soLuong} — ${money(p.donGia*p.soLuong)}`)
        line('Giảm giá: '+money(receipt.detail.tienGiamGia));line('Tổng thanh toán: '+money(receipt.total),'h3');line('Cảm ơn quý khách!');w.print()
    }
    return <div className="polo-pos">
        <style>{`
.polo-pos{display:flex;flex-direction:column;gap:16px;min-width:0;color:#19263e}
.polo-pos .pos-header{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}
.polo-pos .ant-card{border-radius:12px}
.polo-pos .ant-btn-primary{background:#1f2a44}
.polo-pos .ant-btn-primary:disabled{background:#f0f0f0}
.polo-pos .pos-img{width:48px;height:56px;border-radius:6px;object-fit:cover;background:#f5f6f8}
.polo-pos .pos-placeholder{display:grid;place-items:center;color:#8b95a5}
.polo-pos .pos-muted{font-size:12px;color:#697386}
.polo-pos .pos-label{font-weight:600;margin:14px 0 6px}
.polo-pos .pos-total{display:flex;justify-content:space-between;align-items:center;gap:8px;margin:10px 0}
.polo-pos .pos-grand{font-size:19px;background:#f4f6fa;border-radius:8px;padding:12px;color:#19263e}
.polo-pos .ant-table-cell{overflow-wrap:anywhere}
.polo-pos .ant-tabs-nav{margin-bottom:6px}
.polo-pos .pos-invoice-tab{display:inline-flex;flex-direction:column;align-items:flex-start;gap:2px;line-height:1.3}
.polo-pos .pos-invoice-status{font-size:11px;font-weight:500;color:#9a6700;white-space:nowrap}
.polo-pos .pos-qr{display:flex;flex-direction:column;align-items:center;gap:6px;padding:12px;background:#f4f6fa;border-radius:8px;text-align:center;overflow-wrap:anywhere}
        `}</style>
        <div className="pos-header"><div><Typography.Title level={3} style={{margin:0}}>Bán hàng tại quầy</Typography.Title><Typography.Text type="secondary">Thêm sản phẩm để giữ hàng, thanh toán trực tiếp tại quầy</Typography.Text></div><Button onClick={()=>navigate('/admin/hoa-don')}>Quản lý hóa đơn</Button></div>
        <Card size="small"><Tabs type="editable-card" activeKey={draft.id} onChange={id=>{if(!busy&&!cartBusy)setActive(id)}} onEdit={(key,action)=>action==='add'?addDraft():removeDraft(key)} items={drafts.map((d,i)=>({key:d.id,label:<span className="pos-invoice-tab"><span>Hóa đơn {i+1}</span><span className="pos-invoice-status" role="status">{d.pending ? 'Chờ phản hồi' : d.items.length ? 'Đang giữ hàng' : 'Chưa có sản phẩm'}</span></span>,closable:!busy&&!cartBusy&&!d.pending}))}/><Typography.Text type="secondary">Hóa đơn không thao tác trong 60 phút sẽ tự động giải phóng hàng.</Typography.Text></Card>
        {draft.pending && <Alert type="warning" showIcon message="Giao dịch chưa nhận được phản hồi. Không tạo lại hóa đơn; hãy thử xác nhận lại bằng cùng mã yêu cầu." action={<Button loading={busy} onClick={submit}>Xác nhận lại</Button>}/>}
        <Row gutter={[16,16]}>
            <Col xs={24} xl={14}><Card title="Danh sách sản phẩm" extra={<Button icon={<ReloadOutlined/>} loading={loading} onClick={reloadProducts}>Tải lại</Button>}>
                <Space.Compact style={{width:'100%',marginBottom:12}}><Input value={keyword} onChange={e=>setKeyword(e.target.value)} onPressEnter={()=>{if(keyword.trim())setPage(1)}} placeholder="Tên, mã sản phẩm hoặc mã sản phẩm chi tiết"/><Button icon={<BarcodeOutlined/>} onClick={openScan} disabled={locked}>Quét mã</Button></Space.Compact>
                <Row gutter={[8,8]} style={{marginBottom:12}}>{[[category,setCategory,'Danh mục','danhMuc'],[brand,setBrand,'Thương hiệu','thuongHieu'],[color,setColor,'Màu sắc','mau'],[size,setSize,'Kích cỡ','size']].map(([v,set,label,k])=><Col span={12} md={6} key={k}><Select style={{width:'100%'}} allowClear value={v} onChange={set} placeholder={label} options={opts(k)}/></Col>)}</Row>
                <Table rowKey="id" size="small" loading={loading} dataSource={filtered} pagination={{current:page,onChange:setPage,pageSize:8,showSizeChanger:false}} columns={[
                    {title:'Sản phẩm',render:(_,p)=><Space>{p.anh?<img className="pos-img" src={imageUrl(p.anh)} alt=""/>:<div className="pos-img pos-placeholder"><ShoppingCartOutlined/></div>}<div><b>{p.ten}</b><div className="pos-muted">Mã sản phẩm chi tiết: {p.ma || "—"} · {p.mau} / {p.size}</div><div className="pos-muted">{p.danhMuc}</div></div></Space>},
                    {title:'Giá bán',render:(_,p)=><><b>{money(p.gia)}</b>{p.giaGoc>p.gia&&<div><Typography.Text delete type="secondary">{money(p.giaGoc)}</Typography.Text></div>}</>},
                    {title:'Tồn',render:(_,p)=><Tag color={p.ton?'green':'red'}>{p.ton}</Tag>},
                    {title:'',render:(_,p)=><Button type="primary" icon={<PlusOutlined/>} disabled={locked} onClick={()=>add(p)}/>}
                ]}/></Card></Col>
            <Col xs={24} xl={10}><Card title={<Space><ShoppingCartOutlined/>Giỏ hàng <Tag>{draft.items.reduce((n,p)=>n+p.qty,0)} SP</Tag></Space>}>
                <Table rowKey="id" size="small" pagination={false} dataSource={draft.items} locale={{emptyText:'Chưa có sản phẩm'}} columns={[
                    {title:'Sản phẩm',render:(_,p)=><><b>{p.ten}</b><div className="pos-muted">Mã sản phẩm chi tiết: {p.ma || "—"}</div><div className="pos-muted">{p.mau} / {p.size}</div></>},
                    {title:'SL',render:(_,p)=><PosQuantity key={`${draft.id}-${p.id}`} quantity={p.qty} disabled={locked} onCommit={v=>changeQty(p,v)}/>},
                    {title:'Tạm tính',render:(_,p)=>money((products.find(x=>x.id===p.id)?.gia??p.gia)*p.qty)},
                    {title:'',render:(_,p)=><Button type="text" danger icon={<DeleteOutlined/>} disabled={locked} aria-label="Xóa sản phẩm khỏi giỏ hàng" onClick={()=>confirmRemoveItem(p)}/>}
                ]}/><Divider/>
                <div className="pos-label">Khách hàng</div><Select showSearch filterOption={false} allowClear style={{width:'100%'}} placeholder="Khách lẻ / tìm tên, SĐT" disabled={locked} value={draft.customer?.id} onSearch={setCustomerSearch} options={[...new Map([...(draft.customer?[draft.customer]:[]),...customers].map(c=>[c.id,c])).values()].map(c=>({value:c.id,label:`${c.ten} · ${c.sdt||''}`}))} onChange={id=>persistDraftMeta({customer:[...customers,draft.customer].find(c=>c?.id===id)||null})}/>
                <div className="pos-label">Phiếu giảm giá</div><Select allowClear disabled={locked||!draft.items.length} style={{width:'100%'}} placeholder="Chọn phiếu đủ điều kiện" value={draft.voucher} options={(actualQuote?.vouchers||[]).map(v=>({value:v.code,label:`${v.code} — ${v.name} (${money(v.discount)})`}))} onChange={v=>persistDraftMeta({voucher:v||null,transferRef:''})}/>
                {quoteError&&<Alert style={{marginTop:12}} type="error" message={quoteError} action={<Button size="small" disabled={locked} onClick={()=>{patch({voucher:null});reloadProducts()}}>Tải lại</Button>}/>}
                <Divider/><div className="pos-total"><span>Tiền hàng</span><b>{actualQuote?money(actualQuote.subtotal):'—'}</b></div><div className="pos-total"><span>Giảm giá</span><b style={{color:'#16805c'}}>{actualQuote?money(actualQuote.discount):'—'}</b></div><div className="pos-total pos-grand"><span>Khách cần trả</span><b>{actualQuote?money(actualQuote.total):quoting?'Đang tính…':'—'}</b></div>
                <div className="pos-label">Phương thức thanh toán</div><Radio.Group optionType="button" buttonStyle="solid" disabled={locked} value={draft.method} onChange={e=>patch({method:e.target.value,transferRef:''})} options={['Tiền mặt','Chuyển khoản']}/>
                {draft.method==='Tiền mặt'?<><div className="pos-label">Tiền khách đưa</div><Space.Compact style={{width:'100%'}}><InputNumber min={0} precision={0} style={{width:'100%'}} disabled={locked} value={draft.received} onChange={v=>patch({received:v})} placeholder="VNĐ"/><Button disabled={locked||!actualQuote} onClick={()=>patch({received:actualQuote.total})}>Vừa đủ</Button></Space.Compact><div className="pos-total"><span>Tiền trả lại</span><b>{money(Math.max(0,(draft.received||0)-(actualQuote?.total||0)))}</b></div></>:<><div className="pos-label">QR chuyển khoản <Button size="small" type="link" disabled={locked} onClick={()=>{setBankEdit({...bank});setBankOpen(true)}}>Cấu hình tài khoản</Button></div>
                    {!validBank(bank)?<Alert type="warning" showIcon message="Chưa cấu hình tài khoản nhận tiền" description="Nhập BIN ngân hàng và số tài khoản thật để tạo VietQR."/>:qrValue?<div className="pos-qr"><QRCode value={qrValue} size={200}/><b>{money(qrTotal)}</b><div>{bank.name || 'Tài khoản nhận tiền'} · {bank.account}</div><div>BIN: {bank.bin}</div><div>Nội dung: {transferNote(draft.id)}</div><Typography.Text type="secondary">Kiểm tra đúng người nhận trên ứng dụng ngân hàng trước khi chuyển.</Typography.Text></div>:<Alert type="info" message="QR tự hiện khi có tổng tiền hợp lệ theo VNĐ nguyên."/>}
                    <div className="pos-label">Mã giao dịch đã đối soát</div><Input maxLength={50} disabled={locked} value={draft.transferRef} onChange={e=>patch({transferRef:e.target.value})} placeholder="Nhập sau khi kiểm tra tiền đã vào tài khoản"/><Typography.Text type="secondary">QR tự cập nhật số tiền; nhân viên vẫn phải đối soát tiền thực nhận.</Typography.Text></>}
                <Button block size="large" type="primary" style={{marginTop:16}} disabled={locked||!canPay} onClick={()=>setConfirm(true)}>THANH TOÁN</Button>
            </Card></Col>
        </Row>
        <Modal title="Quét mã sản phẩm" open={scanOpen} onCancel={closeScan} afterOpenChange={open=>{if(open)scanInput.current?.focus()}} footer={<Button onClick={closeScan}>Đóng</Button>}>
            <Typography.Paragraph type="secondary">Mở camera và đưa mã QR biến thể vào khung hình, hoặc nhập mã (Enter) để tự động thêm 1 sản phẩm vào giỏ. Nhập mã sản phẩm chi tiết cũng thêm tự động nếu chỉ khớp một biến thể; mã sản phẩm gốc sẽ hiện danh sách lựa chọn.</Typography.Paragraph>
            <Space.Compact style={{width:'100%'}}><Input ref={scanInput} disabled={scanning} value={scanCode} onChange={e=>setScanCode(e.target.value)} onPressEnter={()=>scan()} placeholder="Đưa mã vào quét hoặc nhập mã"/><Button type="primary" loading={scanning} onClick={()=>scan()}>Quét / Tìm</Button></Space.Compact>
            <Button disabled={scanning} style={{marginTop:12}} onClick={()=>{setCameraError('');setCameraOn(v=>!v)}}>{cameraOn?'Tắt camera':'Mở camera'}</Button>
            {cameraOn&&<video ref={videoRef} autoPlay muted playsInline style={{width:'100%',maxHeight:260,marginTop:12}}/>}
            {cameraError&&<Alert style={{marginTop:12}} type="warning" title={cameraError}/>}
            {scanMatches!==null&&<Table style={{marginTop:12}} size="small" rowKey="id" pagination={false} dataSource={scanMatches} locale={{emptyText:'Không tìm thấy sản phẩm'}} columns={[{title:'Sản phẩm',render:(_,p)=><><b>{p.ten}</b><div>Mã sản phẩm chi tiết: {p.ma || "—"} · {p.mau} / {p.size}</div></>},{title:'Tồn',dataIndex:'ton'},{title:'Giá',render:(_,p)=>money(p.gia)},{title:'',render:(_,p)=><Button type="primary" disabled={locked||scanning} onClick={async()=>{if(await add(p))closeScan()}}>Thêm</Button>}]}/>}
        </Modal>
        <Modal title="Cấu hình tài khoản nhận chuyển khoản" open={bankOpen} onCancel={()=>setBankOpen(false)} onOk={saveBank} okText="Lưu tài khoản" cancelText="Hủy">
            <Alert type="info" showIcon message="Cấu hình một lần trên trình duyệt này bằng tài khoản thật của cửa hàng."/>
            <p>BIN ngân hàng (6 chữ số)</p><Input value={bankEdit.bin} maxLength={6} onChange={e=>setBankEdit(b=>({...b,bin:e.target.value}))} placeholder="Mã BIN của ngân hàng nhận"/>
            <p>Số tài khoản</p><Input value={bankEdit.account} maxLength={19} onChange={e=>setBankEdit(b=>({...b,account:e.target.value}))}/>
            <p>Tên chủ tài khoản (hiển thị)</p><Input value={bankEdit.name} maxLength={100} onChange={e=>setBankEdit(b=>({...b,name:e.target.value}))}/>
        </Modal>
        <Modal title="Xác nhận thanh toán" open={confirm} onCancel={()=>{if(!busy)setConfirm(false)}} onOk={submit} confirmLoading={busy} okText="Xác nhận thanh toán" cancelText="Quay lại" okButtonProps={{disabled:!canPay&&!draft.pending}} maskClosable={!busy}>
            <p>Khách hàng: {draft.customer?.ten||'Khách lẻ'}</p><p>Phương thức: {draft.method}</p><p>Số lượng: {draft.items.reduce((n,p)=>n+p.qty,0)}</p><p>Tổng tiền: <b>{money(actualQuote?.total??draft.pending?.expectedTotal)}</b></p><Alert type="info" message="Chỉ xác nhận khi đã nhận đủ tiền. Hóa đơn sẽ hoàn thành."/>
        </Modal>
        <Modal title="Thanh toán thành công" open={!!receipt} onCancel={()=>setReceipt(null)} footer={<Space><Button onClick={()=>navigate('/admin/hoa-don')}>Quản lý hóa đơn</Button><Button icon={<PrinterOutlined/>} onClick={printReceipt}>In hóa đơn</Button><Button type="primary" onClick={()=>setReceipt(null)}>Tiếp tục bán</Button></Space>}><p>Mã hóa đơn: <b>{receipt?.code}</b></p><p>Tổng thanh toán: <b>{money(receipt?.total)}</b></p><Tag color="green">Đã hoàn thành · Đã thanh toán</Tag></Modal>
    </div>
}

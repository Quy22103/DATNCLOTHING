import { useEffect, useState } from 'react'
import { App } from 'antd'

// Ô nhập số lượng: gõ số rồi bấm Enter hoặc bấm ra ngoài để áp dụng.
// Số vượt tồn kho thì hạ xuống bằng tồn kho và hiện thông báo trên đầu màn hình
// (giống màn hình bán hàng tại quầy); để trống, gõ 0 hoặc chữ thì trả về số cũ.
// ten: tên sản phẩm (kèm màu / size) để đưa vào thông báo, không bắt buộc.
export default function QtyInput({ value, max = 99, onChange, ten = '', disabled = false }) {
    const { message } = App.useApp()
    const [draft, setDraft] = useState(String(value))

    useEffect(() => { setDraft(String(value)) }, [value])

    const commit = () => {
        const n = parseInt(draft, 10)
        const hi = Math.min(99, max)
        if (!Number.isFinite(n) || n < 1 || hi < 1) {
            setDraft(String(value))
            if (draft !== '' && n < 1) message.warning('Vui lòng nhập số lượng nguyên lớn hơn 0')
            return
        }
        if (n > hi) {
            message.warning(max > 99 && n > 99
                ? 'Mỗi sản phẩm tối đa 99 trong một đơn hàng'
                : `${ten ? `Sản phẩm ${ten} chỉ` : 'Chỉ'} còn ${hi} sản phẩm trong kho. Không thể chọn ${n}.`)
        }
        const q = Math.min(n, hi)
        setDraft(String(q))
        if (q !== value) onChange(q)
    }

    return (
        <input className="qin" type="text" inputMode="numeric" aria-label="Số lượng" maxLength={2}
               value={draft} disabled={disabled}
               onChange={e => setDraft(e.target.value.replace(/\D/g, ''))}
               onFocus={e => e.target.select()}
               onBlur={commit}
               onKeyDown={e => { if (e.key === 'Enter') e.currentTarget.blur() }} />
    )
}

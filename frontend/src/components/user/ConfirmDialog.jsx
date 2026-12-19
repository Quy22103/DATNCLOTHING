import { useEffect, useRef } from 'react'

// Hộp thoại xác nhận dùng chung: Esc hoặc bấm ra ngoài để hủy, Tab xoay vòng giữa hai nút.
// danger = true: nút chính màu đỏ và mặc định chọn sẵn nút "hủy" để tránh bấm nhầm.
export default function ConfirmDialog({
                                          open, title, children, confirmText = 'Xác nhận', cancelText = 'Hủy',
                                          danger = false, busy = false, onConfirm, onCancel,
                                      }) {
    const okRef = useRef(null)
    const cancelRef = useRef(null)
    const busyRef = useRef(busy)
    busyRef.current = busy

    useEffect(() => {
        if (!open) return
        const truoc = document.activeElement
        ;(danger ? cancelRef : okRef).current?.focus()
        const onKey = e => {
            if (e.key === 'Escape' && !busyRef.current) {
                e.preventDefault()
                onCancel()
            } else if (e.key === 'Tab') {
                const a = cancelRef.current, b = okRef.current
                if (!a || !b) return
                const dang = document.activeElement
                if (e.shiftKey && dang === a) { e.preventDefault(); b.focus() }
                else if (!e.shiftKey && dang === b) { e.preventDefault(); a.focus() }
                else if (dang !== a && dang !== b) { e.preventDefault(); a.focus() }
            }
        }
        document.addEventListener('keydown', onKey)
        return () => {
            document.removeEventListener('keydown', onKey)
            truoc?.focus?.()
        }
    }, [open])

    if (!open) return null
    return (
        <div className="cd-overlay" onMouseDown={e => { if (e.target === e.currentTarget && !busy) onCancel() }}>
            <div className="cd-box" role="alertdialog" aria-modal="true" aria-labelledby="cd-title">
                <h3 id="cd-title" className="cd-title">{title}</h3>
                <div className="cd-body">{children}</div>
                <div className="cd-actions">
                    <button type="button" ref={cancelRef} className="btn ghost" disabled={busy} onClick={onCancel}>{cancelText}</button>
                    <button type="button" ref={okRef} className={`btn ${danger ? 'danger' : ''}`} disabled={busy} onClick={onConfirm}>
                        {busy ? 'Đang xử lý...' : confirmText}
                    </button>
                </div>
            </div>
        </div>
    )
}
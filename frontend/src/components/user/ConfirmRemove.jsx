import { useCart } from '../../context/CartContext'
import ConfirmDialog from './ConfirmDialog'

const tenDong = d => (d?.khaDung
    ? `${d.tenSanPham} (${d.mau?.ten} / ${d.size})`
    : (d?.tenSanPham ?? 'Sản phẩm không còn được bán'))

// Hỏi xác nhận trước khi xóa một món khỏi giỏ hàng. target = { id, d } hoặc null (đóng).
export default function ConfirmRemove({ target, onClose }) {
    const { remove } = useCart()
    return (
        <ConfirmDialog
            open={!!target} danger title="Xóa sản phẩm khỏi giỏ hàng?" confirmText="Xóa" cancelText="Giữ lại"
            onCancel={onClose}
            onConfirm={() => { remove(target.id); onClose() }}>
            <p>Bạn có chắc muốn xóa <b>{tenDong(target?.d)}</b> khỏi giỏ hàng không?</p>
        </ConfirmDialog>
    )
}
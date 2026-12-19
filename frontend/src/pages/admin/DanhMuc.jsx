import { useEffect, useMemo, useState } from 'react'
import { Table, Button, Modal, Form, Input, Select, Space, App, Tooltip } from 'antd'
import { PlusOutlined, EditOutlined, FilterOutlined, SearchOutlined, ReloadOutlined } from '@ant-design/icons'
import api from '../../api/axios'

const normalize = (value) => String(value ?? '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/đ/g, 'd').replace(/Đ/g, 'D').toLowerCase()
const styles = `
.dm-page { color: #111827; font-size: 13px; }
.dm-panel { background: #fff; border: 1px solid #eaecf0; border-radius: 10px; padding: 20px 22px; margin-bottom: 18px; }
.dm-heading { display: flex; align-items: center; gap: 9px; font-size: 14px; font-weight: 700; margin-bottom: 19px; }
.dm-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; max-width: 780px; }
.dm-field { display: flex; flex-direction: column; gap: 7px; min-width: 0; }
.dm-field > span, .dm-field-title { font-size: 12px; color: #667085; }
.dm-field .ant-input-affix-wrapper, .dm-field .ant-select-selector { border-radius: 7px !important; min-height: 35px; }
.dm-field .ant-select { width: 100%; height: 35px; }
.dm-bottom { display: flex; justify-content: flex-end; align-items: flex-end; gap: 14px; flex-wrap: wrap; margin-top: 20px; }
.dm-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.dm-actions .ant-btn { height: 34px; background: #f7f8fa; border: 1px solid #e4e7ec; color: #344054; border-radius: 8px; font-size: 12px; font-weight: 600; box-shadow: none; }
.dm-actions .ant-btn:hover { background: #edf0f5 !important; color: #17233e !important; border-color: #cfd6e2 !important; }
.dm-table-panel { padding: 18px 20px 12px; }
.dm-table-panel .ant-table-thead > tr > th { background: #f7f8fa !important; color: #172033 !important; font-size: 12px; font-weight: 700; padding: 14px 12px !important; white-space: nowrap; }
.dm-table-panel .ant-table-tbody > tr > td { font-size: 12px; color: #283142; padding: 14px 12px !important; border-bottom: 1px solid #eef0f3; }
.dm-table-panel .ant-table-tbody > tr:hover > td { background: #f8fafc !important; }
.dm-status { display: inline-block; border-radius: 16px; padding: 5px 12px; font-size: 11px; color: #fff; white-space: nowrap; }
.dm-status-on { background: #1c2847; }
.dm-status-off { background: #98a2b3; }
.dm-table-panel .ant-pagination-item-active { background: #1c2847; border-color: #1c2847; }
.dm-table-panel .ant-pagination-item-active a { color: #fff; }
.dm-table-panel .ant-btn { border-radius: 7px; }
@media (max-width: 650px) { .dm-grid { grid-template-columns: 1fr; } .dm-panel { padding: 14px; } }
`

export default function DanhMuc() {
    const { message, modal } = App.useApp()
    const [rows, setRows] = useState([])
    const [loading, setLoading] = useState(false)
    const [open, setOpen] = useState(false)
    const [editing, setEditing] = useState(null)
    const [saving, setSaving] = useState(false)
    const [search, setSearch] = useState('')
    const [status, setStatus] = useState('all')
    const [page, setPage] = useState(1)
    const [pageSize, setPageSize] = useState(10)
    const [form] = Form.useForm()
    const load = async () => {
        setLoading(true)
        try {
            const response = await api.get('/admin/quan-ly-danh-muc')
            setRows(Array.isArray(response.data) ? response.data : [])
        } catch (err) { message.error(err.response?.data?.message || 'Không tải được danh sách danh mục') }
        finally { setLoading(false) }
    }
    useEffect(() => { load() }, [])
    const filtered = useMemo(() => rows.filter(r =>
        (normalize(r.tenDanhMuc).includes(normalize(search.trim())) || normalize(r.maDanhMuc).includes(normalize(search.trim()))) &&
        (status === 'all' || (status === 'on' ? r.trangThai === true : r.trangThai === false))
    ), [rows, search, status])
    const showForm = (record = null) => {
        setEditing(record)
        form.resetFields()
        form.setFieldsValue(record || { trangThai: true })
        setOpen(true)
    }
    const submit = async () => {
        let values
        try { values = await form.validateFields() } catch { return }
        modal.confirm({
            title: editing ? 'Xác nhận sửa danh mục?' : 'Xác nhận thêm danh mục?',
            content: editing ? 'Bạn có chắc chắn muốn lưu thay đổi này?' : 'Bạn có chắc chắn muốn thêm danh mục mới?',
            okText: editing ? 'Xác nhận sửa' : 'Xác nhận thêm',
            cancelText: 'Kiểm tra lại',
            onOk: async () => {
                setSaving(true)
                try {
                    if (editing) await api.put(`/admin/quan-ly-danh-muc/${editing.id}`, values)
                    else await api.post('/admin/quan-ly-danh-muc', values)
                    message.success(editing ? 'Cập nhật danh mục thành công' : 'Thêm danh mục thành công')
                    setOpen(false)
                    await load()
                } catch (err) {
                    message.error(err.response?.data?.message || err.response?.data?.error || 'Không thể lưu dữ liệu')
                    throw err
                } finally { setSaving(false) }
            },
        })
    }
    const columns = [
        { title: 'STT', width: 70, align: 'center', render: (_, __, i) => (page - 1) * pageSize + i + 1 },
        { title: 'Mã danh mục', dataIndex: 'maDanhMuc', width: 160 },
        { title: 'Tên danh mục', dataIndex: 'tenDanhMuc', width: 220 },
        { title: 'Mô tả', dataIndex: 'moTa', render: v => v || '—' },
        { title: 'Trạng thái', dataIndex: 'trangThai', width: 150,
            render: v => <span className={`dm-status ${v ? 'dm-status-on' : 'dm-status-off'}`}>{v ? 'Hoạt động' : 'Ngừng'}</span> },
        { title: 'Thao tác', width: 110, align: 'center', render: (_, r) =>
                <Space><Tooltip title="Chỉnh sửa"><Button aria-label="Chỉnh sửa danh mục" icon={<EditOutlined />} onClick={() => showForm(r)} /></Tooltip></Space> }
    ]
    return <div className="dm-page">
        <style>{styles}</style>
        <section className="dm-panel">
            <div className="dm-heading"><FilterOutlined /> Bộ lọc tìm kiếm</div>
            <div className="dm-grid">
                <label className="dm-field"><span>Tìm theo mã hoặc tên danh mục</span>
                    <Input allowClear prefix={<SearchOutlined style={{ color: '#98a2b3' }} />} placeholder="Nhập mã hoặc tên danh mục..."
                           value={search} onChange={e => { setSearch(e.target.value); setPage(1) }} /></label>
                <label className="dm-field"><span>Trạng thái</span>
                    <Select value={status} onChange={v => { setStatus(v); setPage(1) }}
                            options={[{ value: 'all', label: 'Tất cả trạng thái' }, { value: 'on', label: 'Hoạt động' }, { value: 'off', label: 'Ngừng' }]} /></label>
            </div>
            <div className="dm-bottom"><div className="dm-actions">
                <Button icon={<ReloadOutlined />} onClick={() => { setSearch(''); setStatus('all'); setPage(1) }}>Đặt lại bộ lọc</Button>
                <Button icon={<ReloadOutlined />} onClick={load}>Tải lại</Button>
                <Button icon={<PlusOutlined />} style={{ background: '#1c2847', color: '#fff', borderColor: '#1c2847' }} onClick={() => showForm()}>Thêm danh mục</Button>
            </div></div>
        </section>
        <section className="dm-panel dm-table-panel">
            <Table rowKey="id" loading={loading} dataSource={filtered} columns={columns} scroll={{ x: 800 }}
                   pagination={{ current: page, pageSize, pageSizeOptions: [10,20,50,100], showSizeChanger: true,
                       position: ['bottomCenter'], showTotal: total => `Tổng ${total} danh mục`,
                       onChange: (p, s) => { setPage(p); setPageSize(s) } }}
                   locale={{ emptyText: 'Không tìm thấy danh mục phù hợp' }} />
        </section>
        <Modal title={editing ? 'Sửa danh mục' : 'Thêm danh mục'} open={open} onCancel={() => setOpen(false)}
               onOk={submit} confirmLoading={saving} okText="Lưu" cancelText="Hủy" destroyOnClose>
            <Form form={form} layout="vertical">
                <Form.Item label="Mã danh mục">
                    <Input
                        value={editing?.maDanhMuc || 'Hệ thống tự động tạo mã khi lưu'}
                        disabled
                    />
                </Form.Item>
                <Form.Item name="tenDanhMuc" label="Tên danh mục" rules={[{ required:true, whitespace:true, message:'Vui lòng nhập tên danh mục' }]}>
                    <Input maxLength={100} /></Form.Item>
                <Form.Item name="moTa" label="Mô tả"><Input.TextArea rows={3} maxLength={255} showCount /></Form.Item>
                <Form.Item name="trangThai" label="Trạng thái"><Select options={[{ value:true, label:'Hoạt động' }, { value:false, label:'Ngừng' }]} /></Form.Item>
            </Form>
        </Modal>
    </div>
}

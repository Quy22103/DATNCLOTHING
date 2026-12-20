import { useEffect, useMemo, useState } from 'react'
import { Table, Button, Modal, Form, Input, Select, DatePicker, Space, Tag, Switch, Card, Divider,
    Descriptions, Popconfirm, Typography, Spin, Row, Col, App } from 'antd'
import { EditOutlined, EyeOutlined, KeyOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons'
import dayjs from 'dayjs'
import api from '../../api/axios'
import { vnd } from '../../data/products'

const PHONE = /^(0|\+84)\d{9}$/
const ORDER_COLOR = {
    'Chờ xác nhận': 'gold', 'Đã xác nhận': 'blue', 'Đang giao hàng': 'processing',
    'Đã hoàn thành': 'green', 'Đã hủy': 'red',
}
const fmt = (v, f = 'DD/MM/YYYY') => (v ? dayjs(v).format(f) : '—')

export default function KhachHang() {
    const { message, modal } = App.useApp()
    const [data, setData] = useState([])
    const [loading, setLoading] = useState(false)
    const [search, setSearch] = useState('')
    const [statusFilter, setStatusFilter] = useState('all')
    const [genderFilter, setGenderFilter] = useState('all')
    const [createOpen, setCreateOpen] = useState(false)
    const [createForm] = Form.useForm()
    const [detailOpen, setDetailOpen] = useState(false)
    const [detail, setDetail] = useState(null)

    const [editOpen, setEditOpen] = useState(false)
    const [saving, setSaving] = useState(false)
    const [editingId, setEditingId] = useState(null)
    const [form] = Form.useForm()

    const load = async () => {
        setLoading(true)
        try {
            const res = await api.get('/admin/khach-hang')
            setData(res.data)
        } catch {
            message.error('Không tải được dữ liệu. Kiểm tra backend đã chạy chưa.')
        } finally {
            setLoading(false)
        }
    }

    useEffect(() => { load() }, [])

    const resetFilters = () => {
        setSearch('')
        setStatusFilter('all')
        setGenderFilter('all')
    }

    const createCustomer = async () => {
        const values = await createForm.validateFields()
        modal.confirm({
            title: 'Xác nhận thêm khách hàng mới?',
            content: `Khách hàng "${values.hoVaTen}" sẽ được thêm vào hệ thống.`,
            okText: 'Xác nhận', cancelText: 'Hủy',
            onOk: () => doCreate(values),
        })
    }

    const doCreate = async values => {
        const body = {
            ...values,
            ngaySinh: values.ngaySinh ? values.ngaySinh.format('YYYY-MM-DD') : null,
            diaChi: values.diaChi,
        }
        setSaving(true)
        try {
            await api.post('/admin/khach-hang', body)
            message.success('Thêm khách hàng mới thành công')
            setCreateOpen(false)
            createForm.resetFields()
            await load()
        } catch (e) {
            message.error(e.response?.data?.message ?? 'Không thể thêm khách hàng')
        } finally {
            setSaving(false)
        }
    }

    const loadDetail = async id => {
        try {
            const res = await api.get(`/admin/khach-hang/${id}`)
            setDetail(res.data)
        } catch {
            message.error('Không tải được thông tin khách hàng')
            setDetailOpen(false)
        }
    }

    const openDetail = id => {
        setDetail(null)
        setDetailOpen(true)
        loadDetail(id)
    }

    const openEdit = k => {
        setEditingId(k.id)
        form.resetFields()
        form.setFieldsValue({ ...k, ngaySinh: k.ngaySinh ? dayjs(k.ngaySinh) : null })
        setEditOpen(true)
    }

    const submit = async () => {
        const values = await form.validateFields()
        modal.confirm({
            title: 'Xác nhận cập nhật thông tin khách hàng?',
            content: `Thông tin của khách hàng "${values.hoVaTen}" sẽ được thay đổi.`,
            okText: 'Xác nhận', cancelText: 'Hủy',
            onOk: () => doUpdate(values),
        })
    }

    const doUpdate = async values => {
        const body = { ...values, ngaySinh: values.ngaySinh ? values.ngaySinh.format('YYYY-MM-DD') : null }
        setSaving(true)
        try {
            await api.put(`/admin/khach-hang/${editingId}`, body)
            message.success('Cập nhật khách hàng thành công')
            setEditOpen(false)
            load()
            if (detailOpen) loadDetail(editingId)
        } catch (e) {
            message.error(e.response?.data?.message ?? 'Có lỗi xảy ra')
        } finally {
            setSaving(false)
        }
    }

    const toggle = (r, value) => {
        modal.confirm({
            title: value ? 'Xác nhận mở khóa tài khoản?' : 'Xác nhận khóa tài khoản?',
            content: value
                ? `Khách hàng "${r.hoVaTen}" sẽ có thể đăng nhập trở lại.`
                : `Khách hàng "${r.hoVaTen}" sẽ không thể đăng nhập cho đến khi được mở khóa.`,
            okText: 'Xác nhận', cancelText: 'Hủy',
            onOk: () => doToggle(r, value),
        })
    }

    const doToggle = async (r, value) => {
        try {
            await api.put(`/admin/khach-hang/${r.id}/trang-thai`, null, { params: { value } })
            message.success(value ? 'Đã mở khóa tài khoản' : 'Đã khóa tài khoản')
        } catch (e) {
            message.error(e.response?.data?.message ?? 'Không đổi được trạng thái')
        }
        load()
    }

    const resetPassword = async id => {
        try {
            const { data: res } = await api.post(`/admin/khach-hang/${id}/dat-lai-mat-khau`)
            modal.info({
                title: 'Đã đặt lại mật khẩu',
                content: (
                    <div>
                        <p>Mật khẩu tạm của khách hàng:</p>
                        <Typography.Text code copyable style={{ fontSize: 18 }}>{res.matKhauMoi}</Typography.Text>
                        <p style={{ marginTop: 12 }}>Mật khẩu chỉ hiển thị một lần này. Hãy gửi cho khách và yêu cầu đổi lại sau khi đăng nhập.</p>
                    </div>
                ),
            })
        } catch (e) {
            message.error(e.response?.data?.message ?? 'Không đặt lại được mật khẩu')
        }
    }

    const filtered = useMemo(() => data.filter(d => {
        const text = [
            d.maKhachHang,
            d.hoVaTen,
            d.soDienThoai,
            d.email
        ].join(' ').toLowerCase()

        return text.includes(search.toLowerCase())
            && (
                statusFilter === 'all'
                || (statusFilter === 'on' ? d.trangThai : !d.trangThai)
            )
            && (
                genderFilter === 'all'
                || d.gioiTinh === genderFilter
            )
    }), [data, search, statusFilter, genderFilter])

    const columns = [
        { title: 'STT', width: 60, render: (_, __, i) => i + 1 },
        { title: 'Mã', dataIndex: 'maKhachHang', width: 80 },
        { title: 'Họ và tên', dataIndex: 'hoVaTen', width: 170 },
        { title: 'Số điện thoại', dataIndex: 'soDienThoai', width: 130 },
        { title: 'Email', dataIndex: 'email', width: 210 },
        { title: 'Ngày đăng ký', dataIndex: 'ngayTao', width: 130, render: v => fmt(v) },
        { title: 'Số đơn', dataIndex: 'soDon', width: 80, align: 'right' },
        { title: 'Tổng chi tiêu', dataIndex: 'tongChiTieu', width: 140, align: 'right', render: v => vnd(v) },
        {
            title: 'Trạng thái', dataIndex: 'trangThai', width: 100,
            render: (v, r) => <Switch checked={v} onChange={c => toggle(r, c)} />,
        },
        {
            title: 'Thao tác', width: 110, fixed: 'right',
            render: (_, r) => (
                <Space>
                    <Button icon={<EyeOutlined />} onClick={() => openDetail(r.id)} />
                    <Button icon={<EditOutlined />} onClick={() => openEdit(r)} />
                </Space>
            ),
        },
    ]

    const k = detail?.khachHang

    return (
        <Card title="Quản lý khách hàng">
            <Space style={{ marginBottom: 16 }} wrap>
                <Input.Search placeholder="Tìm theo mã, tên, SĐT, email..." allowClear style={{ width: 320 }}
                              onChange={e => setSearch(e.target.value)} />
                <Select value={statusFilter} onChange={setStatusFilter} style={{ width: 170 }}
                        options={[{ value: 'all', label: 'Tất cả trạng thái' }, { value: 'on', label: 'Đang hoạt động' }, { value: 'off', label: 'Đã khóa' }]} />
                <Select value={genderFilter} onChange={setGenderFilter} style={{ width: 145 }}
                        options={[{ value: 'all', label: 'Tất cả giới tính' }, ...['Nam', 'Nữ', 'Khác'].map(v => ({ value: v, label: v }))]} />
                <Button icon={<ReloadOutlined />} onClick={resetFilters}>Đặt lại bộ lọc</Button>
                <Button type="primary" icon={<PlusOutlined />} onClick={() => { createForm.resetFields(); setCreateOpen(true) }}>Thêm khách hàng mới</Button>
            </Space>
            <Table rowKey="id" loading={loading} dataSource={filtered} columns={columns}
                   pagination={{ pageSize: 8 }} scroll={{ x: 1150 }} />

            <Modal title="Thêm khách hàng mới" open={createOpen} onCancel={() => setCreateOpen(false)}
                   onOk={createCustomer} confirmLoading={saving} okText="Lưu khách hàng mới"
                   cancelText="Hủy" width={900} destroyOnHidden>
                <Form form={createForm} layout="vertical" initialValues={{ gioiTinh: 'Nam' }}>
                    <Typography.Title level={5}>THÔNG TIN CHUNG KHÁCH HÀNG</Typography.Title>
                    <Row gutter={16}>
                        <Col xs={24} md={12}>
                            <Form.Item name="hoVaTen" label="Họ và tên *" rules={[{ required: true, whitespace: true, message: 'Nhập họ và tên' }]}>
                                <Input maxLength={100} placeholder="Nhập họ tên..." />
                            </Form.Item>
                        </Col>
                        <Col xs={24} md={12}>
                            <Form.Item name="tenTaiKhoan" label="Tên tài khoản *" rules={[{ required: true, whitespace: true, message: 'Nhập tên tài khoản' }]}>
                                <Input maxLength={120} placeholder="Nhập tên tài khoản..." />
                            </Form.Item>
                        </Col>
                        <Col xs={24} md={12}>
                            <Form.Item name="matKhau" label="Mật khẩu *" rules={[{ required: true, min: 6, message: 'Mật khẩu tối thiểu 6 ký tự' }]}>
                                <Input.Password placeholder="Nhập mật khẩu..." />
                            </Form.Item>
                        </Col>
                        <Col xs={24} md={12}>
                            <Form.Item name="email" label="Email *" rules={[{ required: true, type: 'email', message: 'Nhập email hợp lệ' }]}>
                                <Input maxLength={120} placeholder="example@gmail.com" />
                            </Form.Item>
                        </Col>
                        <Col xs={24} md={12}>
                            <Form.Item name="soDienThoai" label="Số điện thoại *" rules={[{ required: true, message: 'Nhập số điện thoại' }, { pattern: PHONE, message: 'Số điện thoại không hợp lệ' }]}>
                                <Input maxLength={15} placeholder="Nhập số điện thoại..." />
                            </Form.Item>
                        </Col>
                        <Col xs={24} md={12}>
                            <Form.Item name="ngaySinh" label="Ngày sinh">
                                <DatePicker format="DD/MM/YYYY" style={{ width: '100%' }} disabledDate={d => d && d.isAfter(dayjs())} placeholder="Chọn ngày sinh" />
                            </Form.Item>
                        </Col>
                        <Col span={24}>
                            <Form.Item name="gioiTinh" label="Giới tính *" rules={[{ required: true, message: 'Chọn giới tính' }]}>
                                <Select options={['Nam', 'Nữ', 'Khác'].map(v => ({ value: v, label: v }))} />
                            </Form.Item>
                        </Col>
                    </Row>
                    <Typography.Title level={5} style={{ marginTop: 8 }}>ĐỊA CHỈ NHẬN HÀNG MẶC ĐỊNH</Typography.Title>
                    <Row gutter={16}>
                        <Col span={24}>
                            <Form.Item name={['diaChi', 'duong']} label="Số nhà / Đường *" rules={[{ required: true, whitespace: true, message: 'Nhập số nhà/đường' }]}>
                                <Input maxLength={100} placeholder="VD: 12A Nguyễn Trãi..." />
                            </Form.Item>
                        </Col>
                        <Col xs={24} md={8}>
                            <Form.Item name={['diaChi', 'tinhThanhPho']} label="Tỉnh/Thành *" rules={[{ required: true, message: 'Nhập tỉnh/thành' }]}>
                                <Input maxLength={45} placeholder="Nhập tỉnh/thành phố" />
                            </Form.Item>
                        </Col>
                        <Col xs={24} md={8}>
                            <Form.Item name={['diaChi', 'quanHuyen']} label="Quận/Huyện *" rules={[{ required: true, message: 'Nhập quận/huyện' }]}>
                                <Input maxLength={45} placeholder="Nhập quận/huyện" />
                            </Form.Item>
                        </Col>
                        <Col xs={24} md={8}>
                            <Form.Item name={['diaChi', 'xaPhuong']} label="Phường/Xã *" rules={[{ required: true, message: 'Nhập phường/xã' }]}>
                                <Input maxLength={45} placeholder="Nhập phường/xã" />
                            </Form.Item>
                        </Col>
                    </Row>
                    <Typography.Text type="secondary">Địa chỉ này sẽ được lưu làm địa chỉ nhận hàng mặc định của khách hàng.</Typography.Text>
                </Form>
            </Modal>

            <Modal
                title={k ? `Thông tin khách hàng: ${k.maKhachHang}` : 'Thông tin khách hàng'}
                open={detailOpen}
                onCancel={() => setDetailOpen(false)}
                width={820}
                destroyOnHidden
                footer={k ? [
                    <Popconfirm key="reset" title="Đặt lại mật khẩu cho khách này?" description="Mật khẩu cũ sẽ không còn dùng được."
                                okText="Đặt lại" cancelText="Hủy" onConfirm={() => resetPassword(k.id)}>
                        <Button icon={<KeyOutlined />}>Đặt lại mật khẩu</Button>
                    </Popconfirm>,
                    <Button key="edit" icon={<EditOutlined />} onClick={() => { setDetailOpen(false); openEdit(k) }}>Sửa thông tin</Button>,
                    <Button key="close" onClick={() => setDetailOpen(false)}>Đóng</Button>,
                ] : null}
            >
                {!detail ? <div style={{ textAlign: 'center', padding: 40 }}><Spin /></div> : (
                    <Space direction="vertical" size="middle" style={{ width: '100%' }}>
                        <Divider orientation="left" style={{ margin: 0 }}>Thông tin khách hàng</Divider>
                        <Descriptions bordered size="small" column={2}
                                      items={[
                                          { key: 'ma', label: 'Mã khách hàng', children: k.maKhachHang },
                                          { key: 'ten', label: 'Họ và tên', children: k.hoVaTen },
                                          { key: 'gt', label: 'Giới tính', children: k.gioiTinh ?? '—' },
                                          { key: 'ns', label: 'Ngày sinh', children: fmt(k.ngaySinh) },
                                          { key: 'sdt', label: 'Số điện thoại', children: k.soDienThoai },
                                          { key: 'em', label: 'Email', children: k.email },
                                          { key: 'nt', label: 'Ngày đăng ký', children: fmt(k.ngayTao, 'DD/MM/YYYY HH:mm') },
                                          { key: 'tt', label: 'Trạng thái', children: k.trangThai ? <Tag color="green">Đang hoạt động</Tag> : <Tag color="red">Đã khóa</Tag> },
                                          { key: 'sd', label: 'Số đơn', children: k.soDon },
                                          { key: 'ct', label: 'Tổng chi tiêu', children: <b>{vnd(k.tongChiTieu)}</b> },
                                      ]} />

                        <Divider orientation="left" style={{ margin: 0 }}>Địa chỉ ({detail.diaChi.length})</Divider>
                        <Table size="small" rowKey="id" pagination={false} dataSource={detail.diaChi}
                               locale={{ emptyText: 'Chưa có địa chỉ' }}
                               columns={[
                                   { title: 'Địa chỉ', dataIndex: 'diaChiDayDu' },
                                   { title: 'Loại', dataIndex: 'macDinh', width: 120, render: v => v ? <Tag color="blue">Mặc định</Tag> : null },
                               ]} />

                        <Divider orientation="left" style={{ margin: 0 }}>Đơn hàng gần đây</Divider>
                        <Table size="small" rowKey="maHoaDon" pagination={false} dataSource={detail.donGanDay}
                               locale={{ emptyText: 'Chưa có đơn hàng' }}
                               columns={[
                                   { title: 'Mã đơn', dataIndex: 'maHoaDon' },
                                   { title: 'Sản phẩm / Mã sản phẩm chi tiết', dataIndex: 'dong',
                                       render: items => items?.map((item, index) => (
                                           <div key={index} style={{ overflowWrap: 'anywhere' }}>
                                               {item.tenSanPham} × {item.soLuong} <b>{item.maAoChiTiet || '—'}</b>
                                           </div>
                                       )) },
                                   { title: 'Ngày', dataIndex: 'ngayTao', render: v => fmt(v) },
                                   { title: 'Tổng tiền', dataIndex: 'tongTien', align: 'right', render: v => <b>{vnd(v)}</b> },
                                   { title: 'Trạng thái', dataIndex: 'trangThai', render: v => <Tag color={ORDER_COLOR[v]}>{v}</Tag> },
                               ]} />
                    </Space>
                )}
            </Modal>

            <Modal title="Sửa thông tin khách hàng" open={editOpen} forceRender width={620}
                   onOk={submit} confirmLoading={saving} onCancel={() => setEditOpen(false)} okText="Lưu" cancelText="Hủy">
                <Form form={form} layout="vertical">
                    <Row gutter={16}>
                        <Col span={24}>
                            <Form.Item name="hoVaTen" label="Họ và tên" rules={[{ required: true, message: 'Nhập họ và tên' }]}>
                                <Input maxLength={100} />
                            </Form.Item>
                        </Col>
                        <Col xs={24} md={12}>
                            <Form.Item name="gioiTinh" label="Giới tính">
                                <Select allowClear placeholder="Chọn giới tính" options={['Nam', 'Nữ', 'Khác'].map(v => ({ value: v, label: v }))} />
                            </Form.Item>
                        </Col>
                        <Col xs={24} md={12}>
                            <Form.Item name="ngaySinh" label="Ngày sinh">
                                <DatePicker format="DD/MM/YYYY" style={{ width: '100%' }} disabledDate={d => d && d.isAfter(dayjs())} />
                            </Form.Item>
                        </Col>
                        <Col xs={24} md={12}>
                            <Form.Item name="soDienThoai" label="Số điện thoại"
                                       rules={[{ required: true, message: 'Nhập số điện thoại' }, { pattern: PHONE, message: 'Số điện thoại không hợp lệ' }]}>
                                <Input maxLength={15} />
                            </Form.Item>
                        </Col>
                        <Col xs={24} md={12}>
                            <Form.Item name="email" label="Email"
                                       rules={[{ required: true, message: 'Nhập email' }, { type: 'email', message: 'Email không hợp lệ' }]}>
                                <Input maxLength={120} />
                            </Form.Item>
                        </Col>
                    </Row>
                </Form>
            </Modal>
        </Card>
    )
}
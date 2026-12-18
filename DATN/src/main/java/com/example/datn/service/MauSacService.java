package com.example.datn.service;

import com.example.datn.dto.MauSacRequest;
import com.example.datn.entity.MauSac;
import com.example.datn.repository.MauSacRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class MauSacService {
    private final MauSacRepository repo;

    public List<MauSac> getAll() { return repo.findAll(); }

    public MauSac getById(Integer id) {
        return repo.findById(id).orElseThrow(() -> new RuntimeException("Không tìm thấy màu"));
    }

    @Transactional
    public synchronized MauSac create(MauSacRequest r) {
        if (r == null || r.tenMau() == null || r.tenMau().isBlank()) {
            throw new IllegalArgumentException("Tên màu không được để trống");
        }
        MauSac m = new MauSac();
        m.setMaMau(nextCode());
        apply(m, r);
        return repo.save(m);
    }

    @Transactional
    public MauSac update(Integer id, MauSacRequest r) {
        if (r == null || r.tenMau() == null || r.tenMau().isBlank()) {
            throw new IllegalArgumentException("Tên màu không được để trống");
        }
        MauSac m = getById(id);
        apply(m, r);
        return repo.save(m);
    }

//    public void delete(Integer id) { repo.deleteById(id); }

    /** Sinh mã màu tự động theo số lớn nhất hiện có: MAU01, MAU02, ... */
    private String nextCode() {
        Pattern pattern = Pattern.compile("^MAU(\\d+)$", Pattern.CASE_INSENSITIVE);
        int max = repo.findAll().stream()
                .map(MauSac::getMaMau)
                .filter(java.util.Objects::nonNull)
                .mapToInt(code -> {
                    Matcher matcher = pattern.matcher(code.trim());
                    return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
                })
                .max().orElse(0);
        int next = max + 1;
        String candidate;
        do {
            candidate = String.format(Locale.ROOT, "MAU%02d", next++);
        } while (repo.existsByMaMau(candidate));
        return candidate;
    }

    private void apply(MauSac m, MauSacRequest r) {
        m.setTenMau(r.tenMau().trim());
        m.setMaHex(r.maHex());
        m.setMoTa(r.moTa());
        m.setTrangThai(r.trangThai() != null ? r.trangThai() : true);
    }
}

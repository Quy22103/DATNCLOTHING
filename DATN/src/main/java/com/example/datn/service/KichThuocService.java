package com.example.datn.service;

import com.example.datn.entity.KichThuoc;
import com.example.datn.dto.KichThuocRequest;
import com.example.datn.dto.KichThuocResponse;
import com.example.datn.repository.KichThuocRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class KichThuocService {
    private final KichThuocRepository repository;

    @Transactional(readOnly = true)
    public List<KichThuocResponse> all() {
        return repository.findAll().stream().map(this::toResponse).toList();
    }

    @Transactional
    public synchronized KichThuocResponse create(KichThuocRequest input) {
        validate(input);
        KichThuoc item = new KichThuoc();
        item.setMaKichThuoc(nextCode());
        apply(item, input);
        return toResponse(repository.save(item));
    }

    @Transactional
    public KichThuocResponse update(Integer id, KichThuocRequest input) {
        validate(input);
        KichThuoc item = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy kích thước"));
        apply(item, input);
        return toResponse(repository.save(item));
    }

    private void validate(KichThuocRequest input) {
        if (input == null || input.tenKichThuoc() == null || input.tenKichThuoc().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tên kích thước không được để trống");
        }
    }

    /** Sinh mã KichThuoc tự động theo số lớn nhất hiện có: KT01, KT02, ... */
    private String nextCode() {
        Pattern pattern = Pattern.compile("^KT(\\d+)$", Pattern.CASE_INSENSITIVE);
        int max = repository.findAll().stream()
                .map(KichThuoc::getMaKichThuoc)
                .filter(java.util.Objects::nonNull)
                .mapToInt(code -> {
                    Matcher matcher = pattern.matcher(code.trim());
                    return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
                })
                .max().orElse(0);
        int next = max + 1;
        String candidate;
        do {
            candidate = String.format(Locale.ROOT, "KT%02d", next++);
        } while (repository.existsByMaKichThuocIgnoreCase(candidate));
        return candidate;
    }

    private void apply(KichThuoc item, KichThuocRequest input) {
        item.setTenKichThuoc(input.tenKichThuoc().trim());
        item.setMoTa(input.moTa());
        item.setTrangThai(input.trangThai() == null ? true : input.trangThai());
    }


    private KichThuocResponse toResponse(KichThuoc item) {
        return new KichThuocResponse(
                item.getId(), item.getMaKichThuoc(), item.getTenKichThuoc(),
                item.getMoTa(), item.getTrangThai()
        );
    }
}

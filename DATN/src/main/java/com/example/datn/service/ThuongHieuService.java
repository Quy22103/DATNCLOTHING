package com.example.datn.service;

import com.example.datn.entity.ThuongHieu;
import com.example.datn.dto.ThuongHieuRequest;
import com.example.datn.dto.ThuongHieuResponse;
import com.example.datn.repository.ThuongHieuRepository;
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
public class ThuongHieuService {
    private final ThuongHieuRepository repository;

    @Transactional(readOnly = true)
    public List<ThuongHieuResponse> all() {
        return repository.findAll().stream().map(this::toResponse).toList();
    }

    @Transactional
    public synchronized ThuongHieuResponse create(ThuongHieuRequest input) {
        validate(input);
        ThuongHieu item = new ThuongHieu();
        item.setMaThuongHieu(nextCode());
        apply(item, input);
        return toResponse(repository.save(item));
    }

    @Transactional
    public ThuongHieuResponse update(Integer id, ThuongHieuRequest input) {
        validate(input);
        ThuongHieu item = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy thương hiệu"));
        apply(item, input);
        return toResponse(repository.save(item));
    }

    private void validate(ThuongHieuRequest input) {
        if (input == null || input.tenThuongHieu() == null || input.tenThuongHieu().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tên thương hiệu không được để trống");
        }
    }

    /** Sinh mã ThuongHieu tự động theo số lớn nhất hiện có: TH01, TH02, ... */
    private String nextCode() {
        Pattern pattern = Pattern.compile("^TH(\\d+)$", Pattern.CASE_INSENSITIVE);
        int max = repository.findAll().stream()
                .map(ThuongHieu::getMaThuongHieu)
                .filter(java.util.Objects::nonNull)
                .mapToInt(code -> {
                    Matcher matcher = pattern.matcher(code.trim());
                    return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
                })
                .max().orElse(0);
        int next = max + 1;
        String candidate;
        do {
            candidate = String.format(Locale.ROOT, "TH%02d", next++);
        } while (repository.existsByMaThuongHieuIgnoreCase(candidate));
        return candidate;
    }

    private void apply(ThuongHieu item, ThuongHieuRequest input) {
        item.setTenThuongHieu(input.tenThuongHieu().trim());
        item.setMoTa(input.moTa());
        item.setTrangThai(input.trangThai() == null ? true : input.trangThai());
    }


    private ThuongHieuResponse toResponse(ThuongHieu item) {
        return new ThuongHieuResponse(
                item.getId(), item.getMaThuongHieu(), item.getTenThuongHieu(),
                item.getMoTa(), item.getTrangThai()
        );
    }
}

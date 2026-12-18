package com.example.datn.service;

import com.example.datn.entity.ChatLieu;
import com.example.datn.dto.ChatLieuRequest;
import com.example.datn.dto.ChatLieuResponse;
import com.example.datn.repository.ChatLieuRepository;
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
public class ChatLieuService {
    private final ChatLieuRepository repository;

    @Transactional(readOnly = true)
    public List<ChatLieuResponse> all() {
        return repository.findAll().stream().map(this::toResponse).toList();
    }

    @Transactional
    public synchronized ChatLieuResponse create(ChatLieuRequest input) {
        validate(input);
        ChatLieu item = new ChatLieu();
        item.setMaChatLieu(nextCode());
        apply(item, input);
        return toResponse(repository.save(item));
    }

    @Transactional
    public ChatLieuResponse update(Integer id, ChatLieuRequest input) {
        validate(input);
        ChatLieu item = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy chất liệu"));
        apply(item, input);
        return toResponse(repository.save(item));
    }

    private void validate(ChatLieuRequest input) {
        if (input == null || input.tenChatLieu() == null || input.tenChatLieu().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tên chất liệu không được để trống");
        }
    }

    /** Sinh mã ChatLieu tự động theo số lớn nhất hiện có: CL01, CL02, ... */
    private String nextCode() {
        Pattern pattern = Pattern.compile("^CL(\\d+)$", Pattern.CASE_INSENSITIVE);
        int max = repository.findAll().stream()
                .map(ChatLieu::getMaChatLieu)
                .filter(java.util.Objects::nonNull)
                .mapToInt(code -> {
                    Matcher matcher = pattern.matcher(code.trim());
                    return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
                })
                .max().orElse(0);
        int next = max + 1;
        String candidate;
        do {
            candidate = String.format(Locale.ROOT, "CL%02d", next++);
        } while (repository.existsByMaChatLieuIgnoreCase(candidate));
        return candidate;
    }

    private void apply(ChatLieu item, ChatLieuRequest input) {
        item.setTenChatLieu(input.tenChatLieu().trim());
        item.setMoTa(input.moTa());
        item.setTrangThai(input.trangThai() == null ? true : input.trangThai());
    }


    private ChatLieuResponse toResponse(ChatLieu item) {
        return new ChatLieuResponse(
                item.getId(), item.getMaChatLieu(), item.getTenChatLieu(),
                item.getMoTa(), item.getTrangThai()
        );
    }
}

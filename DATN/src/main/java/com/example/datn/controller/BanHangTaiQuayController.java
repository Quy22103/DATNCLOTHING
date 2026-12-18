package com.example.datn.controller;

import com.example.datn.service.BanHangTaiQuayService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/hoa-don/ban-hang-tai-quay")
@RequiredArgsConstructor
public class BanHangTaiQuayController {
    private final BanHangTaiQuayService service;

    @GetMapping("/san-pham")
    public Object products() { return service.products(); }

    @GetMapping("/khach-hang")
    public Object customers(@RequestParam(defaultValue = "") String keyword) { return service.searchCustomers(keyword); }

    @GetMapping("/phieu-cho")
    public Object openDrafts(@AuthenticationPrincipal Jwt jwt) {
        return service.getOpenDrafts(Integer.valueOf(jwt.getSubject()));
    }

    @PutMapping("/phieu-cho/{requestId}/gio-hang")
    public Object updateDraftCart(@AuthenticationPrincipal Jwt jwt,
                                  @PathVariable String requestId,
                                  @RequestBody BanHangTaiQuayService.CartRequest request) {
        return service.updateDraftCart(Integer.valueOf(jwt.getSubject()), requestId, request);
    }

    @DeleteMapping("/phieu-cho/{requestId}")
    public ResponseEntity<Void> cancelDraft(@AuthenticationPrincipal Jwt jwt, @PathVariable String requestId) {
        service.cancelDraft(Integer.valueOf(jwt.getSubject()), requestId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/bao-gia")
    public Object quote(@AuthenticationPrincipal Jwt jwt, @RequestBody BanHangTaiQuayService.Request request) {
        return service.quote(Integer.valueOf(jwt.getSubject()), request);
    }

    @PostMapping("/thanh-toan")
    public Object checkout(@AuthenticationPrincipal Jwt jwt, @RequestBody BanHangTaiQuayService.Request request) {
        return service.checkout(Integer.valueOf(jwt.getSubject()), request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<?> invalid(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
    }
}

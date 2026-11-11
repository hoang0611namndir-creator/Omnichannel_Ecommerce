package com.omni.order.controller;


import com.omni.order.service.CartService;
import com.omni.common.security.AuthUser;
import com.omni.order.service.CartService.CartView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Giỏ hàng của khách đã đăng nhập. Khách vãng lai giữ giỏ ở FE, đăng nhập xong đẩy lên bằng PUT. */
@RestController
@RequestMapping("/api/v1/cart")
public class CartController {

    private final CartService cartService;

    public CartController(CartService cartService) {
        this.cartService = cartService;
    }

    public record SetQuantityRequest(@NotNull UUID skuId, @NotNull @Min(1) @Max(1000) Integer quantity) {
    }

    @GetMapping
    public CartView get() {
        return cartService.view(AuthUser.current().id());
    }

    @PutMapping("/items")
    public CartView setQuantity(@Valid @RequestBody SetQuantityRequest req) {
        return cartService.setQuantity(AuthUser.current().id(), req.skuId(), req.quantity());
    }

    @DeleteMapping("/items/{skuId}")
    public CartView remove(@PathVariable UUID skuId) {
        return cartService.remove(AuthUser.current().id(), skuId);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clear() {
        cartService.clear(AuthUser.current().id());
    }
}

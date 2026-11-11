package com.omni.identity.controller;


import com.omni.identity.service.AddressService;
import com.omni.common.security.AuthUser;
import com.omni.identity.service.AddressService.AddressRequest;
import com.omni.identity.service.AddressService.AddressResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/users/me/addresses")
public class AddressController {

    private final AddressService addressService;

    public AddressController(AddressService addressService) {
        this.addressService = addressService;
    }

    @GetMapping
    public List<AddressResponse> list() {
        return addressService.list(AuthUser.current().id());
    }

    @GetMapping("/{id}")
    public AddressResponse get(@PathVariable UUID id) {
        return addressService.get(AuthUser.current().id(), id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AddressResponse create(@Valid @RequestBody AddressRequest req) {
        return addressService.create(AuthUser.current().id(), req);
    }

    @PutMapping("/{id}")
    public AddressResponse update(@PathVariable UUID id, @Valid @RequestBody AddressRequest req) {
        return addressService.update(AuthUser.current().id(), id, req);
    }

    @PostMapping("/{id}/default")
    public AddressResponse setDefault(@PathVariable UUID id) {
        return addressService.setDefault(AuthUser.current().id(), id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        addressService.delete(AuthUser.current().id(), id);
    }
}

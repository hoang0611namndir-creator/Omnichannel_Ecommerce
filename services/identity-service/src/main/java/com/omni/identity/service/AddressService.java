package com.omni.identity.service;


import com.omni.identity.entity.Address;
import com.omni.identity.repository.AddressRepository;
import com.omni.common.api.BusinessException;
import com.omni.identity.exception.IdentityErrorCode;
import com.omni.identity.dto.AuthDtos;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Sổ địa chỉ giao hàng (FR-IAM-015, 016). Xóa = xóa mềm (đơn cũ vẫn giữ snapshot địa chỉ). */
@Service
public class AddressService {

    static final int MAX_ADDRESSES = 10;

    private final AddressRepository addresses;

    public AddressService(AddressRepository addresses) {
        this.addresses = addresses;
    }

    public record AddressRequest(
            @NotBlank @Size(max = 150) String recipientName,
            @NotBlank @Pattern(regexp = AuthDtos.PHONE_REGEX, message = "Số điện thoại không hợp lệ") String phone,
            @NotBlank @Size(max = 255) String addressLine,
            @NotBlank @Size(max = 100) String ward,
            @NotBlank @Size(max = 100) String district,
            @NotBlank @Size(max = 100) String province,
            Boolean isDefault) {

        boolean makeDefault() {
            return Boolean.TRUE.equals(isDefault);
        }
    }

    public record AddressResponse(UUID id, String recipientName, String phone, String addressLine,
                                  String ward, String district, String province, boolean isDefault) {
        static AddressResponse of(Address a) {
            return new AddressResponse(a.getId(), a.getRecipientName(), a.getPhone(), a.getAddressLine(),
                    a.getWard(), a.getDistrict(), a.getProvince(), a.isDefault());
        }
    }

    @Transactional(readOnly = true)
    public List<AddressResponse> list(UUID userId) {
        return addresses.findByUserIdAndDeletedAtIsNullOrderByIsDefaultDescCreatedAtAsc(userId).stream()
                .map(AddressResponse::of).toList();
    }

    @Transactional(readOnly = true)
    public AddressResponse get(UUID userId, UUID id) {
        return AddressResponse.of(load(userId, id));
    }

    @Transactional
    public AddressResponse create(UUID userId, AddressRequest req) {
        long count = addresses.countByUserIdAndDeletedAtIsNull(userId);
        if (count >= MAX_ADDRESSES) {
            throw new BusinessException(IdentityErrorCode.ADDRESS_LIMIT_REACHED);
        }
        boolean makeDefault = req.makeDefault() || count == 0; // địa chỉ đầu tiên tự là mặc định
        if (makeDefault) {
            addresses.clearDefault(userId);
        }
        Address a = new Address();
        a.setUserId(userId);
        apply(a, req);
        a.setDefault(makeDefault);
        return AddressResponse.of(addresses.saveAndFlush(a));
    }

    @Transactional
    public AddressResponse update(UUID userId, UUID id, AddressRequest req) {
        if (req.makeDefault()) {
            addresses.clearDefault(userId);
        }
        Address a = load(userId, id);
        boolean wasDefault = a.isDefault();
        apply(a, req);
        a.setDefault(req.makeDefault() || wasDefault);
        return AddressResponse.of(addresses.saveAndFlush(a));
    }

    @Transactional
    public AddressResponse setDefault(UUID userId, UUID id) {
        load(userId, id); // kiểm tra tồn tại trước khi bỏ cờ của địa chỉ khác
        addresses.clearDefault(userId);
        Address a = load(userId, id);
        a.setDefault(true);
        return AddressResponse.of(addresses.saveAndFlush(a));
    }

    @Transactional
    public void delete(UUID userId, UUID id) {
        Address a = load(userId, id);
        a.setDeletedAt(Instant.now());
        a.setDefault(false);
    }

    private Address load(UUID userId, UUID id) {
        return addresses.findByIdAndUserIdAndDeletedAtIsNull(id, userId)
                .orElseThrow(() -> new BusinessException(IdentityErrorCode.ADDRESS_NOT_FOUND));
    }

    private static void apply(Address a, AddressRequest req) {
        a.setRecipientName(req.recipientName().trim());
        a.setPhone(req.phone().trim());
        a.setAddressLine(req.addressLine().trim());
        a.setWard(req.ward().trim());
        a.setDistrict(req.district().trim());
        a.setProvince(req.province().trim());
    }
}

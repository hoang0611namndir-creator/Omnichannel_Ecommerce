package com.omni.catalog.exception;

import com.omni.common.api.ErrorCode;
import org.springframework.http.HttpStatus;

public enum CatalogErrorCode implements ErrorCode {
    CATEGORY_NOT_FOUND(HttpStatus.NOT_FOUND, "Không tìm thấy danh mục"),
    CATEGORY_CYCLE(HttpStatus.UNPROCESSABLE_CONTENT, "Danh mục cha không hợp lệ (tạo vòng lặp)"),
    BRAND_NOT_FOUND(HttpStatus.NOT_FOUND, "Không tìm thấy thương hiệu"),
    PRODUCT_NOT_FOUND(HttpStatus.NOT_FOUND, "Không tìm thấy sản phẩm"),
    SKU_NOT_FOUND(HttpStatus.NOT_FOUND, "Không tìm thấy SKU"),
    IMAGE_NOT_FOUND(HttpStatus.NOT_FOUND, "Không tìm thấy ảnh"),
    SLUG_ALREADY_EXISTS(HttpStatus.CONFLICT, "Slug đã tồn tại"),
    SKU_CODE_ALREADY_EXISTS(HttpStatus.CONFLICT, "Mã SKU đã tồn tại"),
    PRODUCT_NOT_PUBLISHABLE(HttpStatus.UNPROCESSABLE_CONTENT, "Sản phẩm cần ít nhất 1 SKU đang bán để xuất bản"),
    INVALID_IMAGE(HttpStatus.BAD_REQUEST, "Ảnh không hợp lệ (chỉ nhận JPEG/PNG/WebP, tối đa 5 MB)"),
    UPSTREAM_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Kho lưu ảnh tạm thời không khả dụng"),
    CONCURRENT_MODIFICATION(HttpStatus.CONFLICT, "Dữ liệu đã bị người khác sửa, vui lòng tải lại");

    private final HttpStatus status;
    private final String defaultMessage;

    CatalogErrorCode(HttpStatus status, String defaultMessage) {
        this.status = status;
        this.defaultMessage = defaultMessage;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String defaultMessage() {
        return defaultMessage;
    }
}

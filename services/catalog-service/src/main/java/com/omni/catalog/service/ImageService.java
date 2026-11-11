package com.omni.catalog.service;


import com.omni.catalog.entity.ProductImage;
import com.omni.catalog.repository.ProductImageRepository;
import com.omni.catalog.exception.CatalogErrorCode;
import com.omni.catalog.dto.ProductDtos.ImageResponse;
import com.omni.catalog.repository.ProductRepository;
import com.omni.catalog.repository.SkuRepository;
import com.omni.common.api.BusinessException;
import com.omni.common.audit.AuditLogger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;

/**
 * Upload ảnh sản phẩm (FR-CAT-009, NFR-SEC-010):
 * kiểm tra loại file bằng "magic bytes" (không tin Content-Type/đuôi file client gửi),
 * tên file trên MinIO do server sinh ({@code products/{productId}/{uuid}.{ext}}).
 */
@Service
public class ImageService {

    static final int MAX_BYTES = 5 * 1024 * 1024;

    private final ProductImageRepository images;
    private final ProductRepository products;
    private final SkuRepository skus;
    private final StorageService storage;
    private final AuditLogger audit;

    public ImageService(ProductImageRepository images, ProductRepository products, SkuRepository skus,
                        StorageService storage, AuditLogger audit) {
        this.images = images;
        this.products = products;
        this.skus = skus;
        this.storage = storage;
        this.audit = audit;
    }

    @Transactional
    public ImageResponse upload(UUID productId, MultipartFile file, UUID skuId, boolean primary, UUID actorId) {
        if (!products.existsById(productId)) {
            throw new BusinessException(CatalogErrorCode.PRODUCT_NOT_FOUND);
        }
        if (skuId != null && skus.findById(skuId).filter(s -> s.getProductId().equals(productId)).isEmpty()) {
            throw new BusinessException(CatalogErrorCode.SKU_NOT_FOUND, "SKU không thuộc sản phẩm này");
        }
        byte[] data = readChecked(file);
        ImageType type = ImageType.detect(data);
        if (type == null) {
            throw new BusinessException(CatalogErrorCode.INVALID_IMAGE);
        }

        String key = "products/" + productId + "/" + UUID.randomUUID() + "." + type.extension;
        storage.put(key, data, type.mimeType);
        // DB rollback → xóa file vừa upload (hành động bù, tránh file mồ côi)
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    storage.deleteQuietly(key);
                }
            }
        });

        boolean makePrimary = primary || images.countByProductId(productId) == 0;
        if (makePrimary) {
            images.clearPrimary(productId);
        }
        ProductImage img = new ProductImage();
        img.setProductId(productId);
        img.setSkuId(skuId);
        img.setStorageKey(key);
        img.setUrl(storage.publicUrl(key));
        img.setMimeType(type.mimeType);
        img.setSizeBytes(data.length);
        int[] size = dimensions(data);
        if (size != null) {
            img.setWidth(size[0]);
            img.setHeight(size[1]);
        }
        img.setPrimary(makePrimary);
        img.setSortOrder((int) images.countByProductId(productId));
        img.setCreatedBy(actorId);
        images.saveAndFlush(img);
        audit.log(actorId, "IMAGE_UPLOADED", "Product", productId, null,
                Map.of("imageId", img.getId().toString(), "key", key), null);
        return ProductReader.toImageResponse(img);
    }

    @Transactional
    public ImageResponse setPrimary(UUID imageId, UUID actorId) {
        ProductImage img = load(imageId);
        images.clearPrimary(img.getProductId());
        img = load(imageId);
        img.setPrimary(true);
        images.saveAndFlush(img);
        return ProductReader.toImageResponse(img);
    }

    /** Xóa dòng DB trước; xóa file MinIO SAU KHI commit (rollback thì file vẫn còn, không mất ảnh). */
    @Transactional
    public void delete(UUID imageId, UUID actorId) {
        ProductImage img = load(imageId);
        String key = img.getStorageKey();
        images.delete(img);
        audit.log(actorId, "IMAGE_DELETED", "Product", img.getProductId(), Map.of("key", key), null, null);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                storage.deleteQuietly(key);
            }
        });
    }

    private ProductImage load(UUID id) {
        return images.findById(id).orElseThrow(() -> new BusinessException(CatalogErrorCode.IMAGE_NOT_FOUND));
    }

    private static byte[] readChecked(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_BYTES) {
            throw new BusinessException(CatalogErrorCode.INVALID_IMAGE);
        }
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new BusinessException(CatalogErrorCode.INVALID_IMAGE);
        }
    }

    /** JPEG/PNG đọc được kích thước bằng ImageIO; WebP thì để trống. */
    private static int[] dimensions(byte[] data) {
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(data));
            return img == null ? null : new int[]{img.getWidth(), img.getHeight()};
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    enum ImageType {
        JPEG("image/jpeg", "jpg"),
        PNG("image/png", "png"),
        WEBP("image/webp", "webp");

        final String mimeType;
        final String extension;

        ImageType(String mimeType, String extension) {
            this.mimeType = mimeType;
            this.extension = extension;
        }

        static ImageType detect(byte[] d) {
            if (d.length >= 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) {
                return JPEG;
            }
            if (d.length >= 8 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G'
                    && d[4] == 0x0D && d[5] == 0x0A && d[6] == 0x1A && d[7] == 0x0A) {
                return PNG;
            }
            if (d.length >= 12 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F'
                    && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P') {
                return WEBP;
            }
            return null;
        }
    }
}

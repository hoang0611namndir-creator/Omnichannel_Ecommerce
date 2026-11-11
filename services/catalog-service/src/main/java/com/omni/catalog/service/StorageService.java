package com.omni.catalog.service;

import com.omni.catalog.exception.CatalogErrorCode;
import com.omni.common.api.BusinessException;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;

/** Đọc/ghi file trên MinIO. Bucket product-images đã được minio-init tạo + cho đọc công khai. */
@Service
public class StorageService {

    private static final Logger log = LoggerFactory.getLogger(StorageService.class);

    private final MinioClient client;
    private final String bucket;
    private final String publicUrl;

    public StorageService(@Value("${omni.minio.endpoint}") String endpoint,
                          @Value("${omni.minio.public-url}") String publicUrl,
                          @Value("${omni.minio.access-key}") String accessKey,
                          @Value("${omni.minio.secret-key}") String secretKey,
                          @Value("${omni.minio.bucket}") String bucket) {
        this.client = MinioClient.builder().endpoint(endpoint).credentials(accessKey, secretKey).build();
        this.bucket = bucket;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    public void put(String key, byte[] data, String contentType) {
        try {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(new ByteArrayInputStream(data), data.length, -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception e) {
            log.error("Không ghi được {} lên MinIO", key, e);
            throw new BusinessException(CatalogErrorCode.UPSTREAM_UNAVAILABLE);
        }
    }

    /** Xóa không chặn luồng chính: lỗi chỉ ghi log (file mồ côi vô hại, có thể dọn sau). */
    public void deleteQuietly(String key) {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (Exception e) {
            log.warn("Không xóa được {} trên MinIO: {}", key, e.getMessage());
        }
    }

    public String publicUrl(String key) {
        return publicUrl + "/" + bucket + "/" + key;
    }
}

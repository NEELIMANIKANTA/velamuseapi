package com.vela.academy;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.io.IOException;
import java.io.InputStream;

/** Academy videos in SeaweedFS through its S3 API (bucket {@code vela.video.bucket}). */
@Slf4j
@Component
@ConditionalOnProperty(name = "vela.video.store", havingValue = "s3", matchIfMissing = true)
public class S3VideoStore implements VideoStore {

    private final S3Client s3;
    private final String bucket;
    private volatile boolean bucketChecked;

    public S3VideoStore(S3Client s3, @Value("${vela.video.bucket:vela-videos}") String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    private void ensureBucket() {
        if (bucketChecked) return;
        try {
            s3.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
        } catch (NoSuchBucketException e) {
            s3.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
            log.info("Created video bucket '{}'", bucket);
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                s3.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
            } else {
                throw e;
            }
        }
        bucketChecked = true;
    }

    @Override
    public void put(String key, InputStream data, long size, String contentType) throws IOException {
        try {
            ensureBucket();
            s3.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentType(contentType)
                    .contentLength(size).build(), RequestBody.fromInputStream(data, size));
        } catch (software.amazon.awssdk.core.exception.SdkException e) {
            throw new IOException("Video storage is not reachable: " + e.getMessage(), e);
        }
    }

    @Override
    public InputStream open(String key, long start, long endInclusive) throws IOException {
        try {
            return s3.getObject(GetObjectRequest.builder().bucket(bucket).key(key)
                    .range("bytes=" + start + "-" + endInclusive).build());
        } catch (software.amazon.awssdk.core.exception.SdkException e) {
            throw new IOException("Video not available: " + e.getMessage(), e);
        }
    }

    @Override
    public void delete(String key) {
        try {
            s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
        } catch (software.amazon.awssdk.core.exception.SdkException e) {
            log.warn("Could not delete video {}: {}", key, e.getMessage());
        }
    }

    @Override
    public String describe() {
        return "SeaweedFS bucket " + bucket;
    }
}

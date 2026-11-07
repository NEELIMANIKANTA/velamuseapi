package com.vela.service.impl;

import com.vela.entity.FileCategory;
import com.vela.entity.Role;
import com.vela.entity.StoredFile;
import com.vela.entity.User;
import com.vela.model.response.FileUploadResponse;
import com.vela.model.response.UserResponse;
import com.vela.repository.StoredFileRepository;
import com.vela.repository.UserRepository;
import com.vela.security.UserPrincipal;
import com.vela.service.StorageService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.io.IOException;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class SeaweedFsStorageServiceImpl implements StorageService {

    private final S3Client s3Client;
    private final StoredFileRepository storedFileRepository;
    private final UserRepository userRepository;

    @Value("${seaweedfs.s3.bucket:esms-documents}")
    private String bucketName;

    @Value("${seaweedfs.s3.auto-create-bucket:false}")
    private boolean autoCreateBucket;

    private static final Set<String> ALLOWED_IMAGE_MIME_TYPES = Set.of(
            "image/jpeg",
            "image/jpg",
            "image/png",
            "image/webp",
            "image/gif",
            "image/svg+xml"
    );

    private static final Set<String> ALLOWED_DOC_MIME_TYPES = Set.of(
            "application/pdf",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "text/plain",
            "text/csv"
    );

    private static final long MAX_AVATAR_SIZE = 5L * 1024 * 1024; // 5 MB
    private static final long MAX_DOCUMENT_SIZE = 15L * 1024 * 1024; // 15 MB

    @PostConstruct
    public void initBucket() {
        if (!autoCreateBucket) {
            log.info("SeaweedFS auto-create-bucket is disabled. Assuming bucket '{}' exists.", bucketName);
            return;
        }

        try {
            s3Client.headBucket(HeadBucketRequest.builder().bucket(bucketName).build());
            log.info("SeaweedFS bucket '{}' exists and is ready.", bucketName);
        } catch (NoSuchBucketException e) {
            log.info("Bucket '{}' does not exist in SeaweedFS. Creating now...", bucketName);
            try {
                s3Client.createBucket(CreateBucketRequest.builder().bucket(bucketName).build());
                log.info("Successfully created SeaweedFS bucket '{}'.", bucketName);
            } catch (Exception createEx) {
                log.warn("Could not create SeaweedFS bucket '{}': {}", bucketName, createEx.getMessage());
            }
        } catch (Exception e) {
            log.warn("Could not verify SeaweedFS bucket '{}' on startup: {}. (Will attempt on request)", bucketName, e.getMessage());
        }
    }

    @Override
    @Transactional
    public FileUploadResponse uploadFile(MultipartFile file, FileCategory category, boolean isPublic, UserPrincipal principal) {
        validateMultipartFile(file, category);

        String originalFilename = sanitizeFilename(file.getOriginalFilename());
        String extension = extractExtension(originalFilename);
        String detectedContentType = detectContentType(file, originalFilename);

        Long salonId = principal != null ? principal.getSalonId() : null;
        Long userId = principal != null ? principal.getUserId() : null;

        String fileId = UUID.randomUUID().toString().replace("-", "");
        String objectKey = generateObjectKey(category, salonId, fileId, extension);

        // Upload stream to SeaweedFS S3
        uploadStreamToS3(file, objectKey, detectedContentType);

        // Save metadata to database
        StoredFile storedFile = StoredFile.builder()
                .fileId(fileId)
                .objectKey(objectKey)
                .bucketName(bucketName)
                .originalFilename(originalFilename)
                .contentType(detectedContentType)
                .fileSize(file.getSize())
                .fileCategory(category != null ? category : FileCategory.DOCUMENT)
                .isPublic(isPublic)
                .uploadedByUserId(userId)
                .salonId(salonId)
                .build();

        StoredFile saved = storedFileRepository.save(storedFile);
        log.info("Uploaded file '{}' to SeaweedFS key '{}' (ID: {})", originalFilename, objectKey, fileId);

        return FileUploadResponse.fromEntity(saved);
    }

    @Override
    @Transactional
    public UserResponse uploadUserAvatar(Long targetUserId, MultipartFile file, UserPrincipal principal) {
        User targetUser = userRepository.findById(targetUserId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + targetUserId));

        // Authorization check: user can upload their own avatar, or admin/manager of same salon can upload
        verifyUserModificationPermission(targetUser, principal);

        // Validate image file
        validateMultipartFile(file, FileCategory.AVATAR);
        if (file.getSize() > MAX_AVATAR_SIZE) {
            throw new IllegalArgumentException("Avatar file size must not exceed 5 MB");
        }

        String originalFilename = sanitizeFilename(file.getOriginalFilename());
        String extension = extractExtension(originalFilename);
        String detectedContentType = detectContentType(file, originalFilename);

        if (!ALLOWED_IMAGE_MIME_TYPES.contains(detectedContentType.toLowerCase())) {
            throw new IllegalArgumentException("Invalid image format. Allowed: JPEG, PNG, WebP, GIF, SVG");
        }

        String fileId = UUID.randomUUID().toString().replace("-", "");
        Long salonId = targetUser.getSalon() != null ? targetUser.getSalon().getSalonId() : null;
        String objectKey = generateObjectKey(FileCategory.AVATAR, salonId, fileId, extension);

        // 1. Upload new avatar stream to SeaweedFS S3 first
        uploadStreamToS3(file, objectKey, detectedContentType);

        // 2. Persist new StoredFile entity
        StoredFile newStoredFile = StoredFile.builder()
                .fileId(fileId)
                .objectKey(objectKey)
                .bucketName(bucketName)
                .originalFilename(originalFilename)
                .contentType(detectedContentType)
                .fileSize(file.getSize())
                .fileCategory(FileCategory.AVATAR)
                .isPublic(true) // Avatars are public for UI profile display
                .uploadedByUserId(principal != null ? principal.getUserId() : targetUserId)
                .salonId(salonId)
                .build();
        storedFileRepository.save(newStoredFile);

        // 3. Keep old avatar URL to safely delete after DB commit
        String oldAvatarUrl = targetUser.getAvatarUrl();

        // 4. Update user record with stable application URL
        String newAvatarUrl = "/api/v1/storage/" + fileId;
        targetUser.setAvatarUrl(newAvatarUrl);
        User savedUser = userRepository.save(targetUser);

        // 5. Safely clean up old S3 object if it was a stored_file
        cleanupOldAvatarObject(oldAvatarUrl);

        log.info("Updated avatar for user ID: {} -> {}", targetUserId, newAvatarUrl);
        return UserResponse.fromEntity(savedUser);
    }

    @Override
    @Transactional
    public UserResponse removeUserAvatar(Long targetUserId, UserPrincipal principal) {
        User targetUser = userRepository.findById(targetUserId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + targetUserId));

        verifyUserModificationPermission(targetUser, principal);

        String oldAvatarUrl = targetUser.getAvatarUrl();
        targetUser.setAvatarUrl(null);
        User savedUser = userRepository.save(targetUser);

        cleanupOldAvatarObject(oldAvatarUrl);
        log.info("Removed avatar for user ID: {}", targetUserId);

        return UserResponse.fromEntity(savedUser);
    }

    @Override
    @Transactional(readOnly = true)
    public ResponseEntity<Resource> serveFile(String fileId, boolean download, UserPrincipal principal) {
        StoredFile storedFile = storedFileRepository.findByFileId(fileId)
                .orElseThrow(() -> new IllegalArgumentException("File not found with ID: " + fileId));

        // Security check for private files
        if (!Boolean.TRUE.equals(storedFile.getIsPublic())) {
            verifyFileAccessPermission(storedFile, principal);
        }

        try {
            GetObjectRequest getRequest = GetObjectRequest.builder()
                    .bucket(storedFile.getBucketName())
                    .key(storedFile.getObjectKey())
                    .build();

            ResponseInputStream<GetObjectResponse> s3Stream = s3Client.getObject(getRequest);
            InputStreamResource resource = new InputStreamResource(s3Stream);

            MediaType mediaType;
            try {
                mediaType = MediaType.parseMediaType(storedFile.getContentType());
            } catch (Exception e) {
                mediaType = MediaType.APPLICATION_OCTET_STREAM;
            }

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(mediaType);
            headers.setContentLength(storedFile.getFileSize());

            String safeName = (storedFile.getOriginalFilename() != null && !storedFile.getOriginalFilename().isBlank())
                    ? storedFile.getOriginalFilename()
                    : "file_" + storedFile.getFileId();

            if (download) {
                headers.setContentDisposition(ContentDisposition.attachment()
                        .filename(safeName, StandardCharsets.UTF_8)
                        .build());
            } else {
                headers.setContentDisposition(ContentDisposition.inline()
                        .filename(safeName, StandardCharsets.UTF_8)
                        .build());

                // Enable HTTP caching for public images (e.g. 7 days for React / React Native / Flutter)
                if (Boolean.TRUE.equals(storedFile.getIsPublic()) && storedFile.getContentType().startsWith("image/")) {
                    headers.setCacheControl(CacheControl.maxAge(7, TimeUnit.DAYS).cachePublic());
                }
            }

            return ResponseEntity.ok()
                    .headers(headers)
                    .body(resource);

        } catch (NoSuchKeyException e) {
            log.error("S3 object key '{}' not found in bucket '{}'", storedFile.getObjectKey(), storedFile.getBucketName());
            throw new IllegalArgumentException("Object not found in storage: " + fileId);
        } catch (Exception e) {
            log.error("Failed to retrieve file from SeaweedFS: {}", e.getMessage(), e);
            throw new RuntimeException("Storage retrieval error: " + e.getMessage());
        }
    }

    @Override
    @Transactional
    public void deleteFile(String fileId, UserPrincipal principal) {
        StoredFile storedFile = storedFileRepository.findByFileId(fileId)
                .orElseThrow(() -> new IllegalArgumentException("File not found with ID: " + fileId));

        verifyFileAccessPermission(storedFile, principal);

        // Delete from SeaweedFS S3
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(storedFile.getBucketName())
                    .key(storedFile.getObjectKey())
                    .build());
            log.info("Deleted S3 object: {}/{}", storedFile.getBucketName(), storedFile.getObjectKey());
        } catch (Exception e) {
            log.warn("Could not delete S3 object: {}", e.getMessage());
        }

        storedFileRepository.delete(storedFile);
        log.info("Deleted stored_file metadata for ID: {}", fileId);
    }

    // =========================================================
    // Helper Methods
    // =========================================================

    private void uploadStreamToS3(MultipartFile file, String objectKey, String contentType) {
        try {
            PutObjectRequest putRequest = PutObjectRequest.builder()
                    .bucket(bucketName)
                    .key(objectKey)
                    .contentType(contentType)
                    .contentLength(file.getSize())
                    .build();

            s3Client.putObject(putRequest, RequestBody.fromInputStream(file.getInputStream(), file.getSize()));
        } catch (IOException e) {
            log.error("IO error reading uploaded multipart stream: {}", e.getMessage(), e);
            throw new RuntimeException("Failed to read file stream: " + e.getMessage());
        } catch (Exception e) {
            log.error("Failed to put object in SeaweedFS S3: {}", e.getMessage(), e);
            throw new RuntimeException("SeaweedFS S3 upload error: " + e.getMessage());
        }
    }

    private void cleanupOldAvatarObject(String oldAvatarUrl) {
        if (oldAvatarUrl == null || !oldAvatarUrl.contains("/api/v1/storage/")) {
            return;
        }

        try {
            int idx = oldAvatarUrl.lastIndexOf("/api/v1/storage/");
            String oldFileId = oldAvatarUrl.substring(idx + "/api/v1/storage/".length()).trim();
            if (oldFileId.contains("?")) {
                oldFileId = oldFileId.substring(0, oldFileId.indexOf("?"));
            }

            storedFileRepository.findByFileId(oldFileId).ifPresent(oldFile -> {
                try {
                    s3Client.deleteObject(DeleteObjectRequest.builder()
                            .bucket(oldFile.getBucketName())
                            .key(oldFile.getObjectKey())
                            .build());
                    log.info("Cleaned up old avatar S3 object: {}", oldFile.getObjectKey());
                } catch (Exception s3Ex) {
                    log.warn("Could not delete old avatar object from SeaweedFS: {}", s3Ex.getMessage());
                }
                storedFileRepository.delete(oldFile);
            });
        } catch (Exception e) {
            log.warn("Non-fatal: Failed to clean up old avatar object: {}", e.getMessage());
        }
    }

    private void validateMultipartFile(MultipartFile file, FileCategory category) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Upload file cannot be empty");
        }

        long maxSize = (category == FileCategory.AVATAR || category == FileCategory.STUDENT_PHOTO || category == FileCategory.STAFF_PHOTO)
                ? MAX_AVATAR_SIZE
                : MAX_DOCUMENT_SIZE;

        if (file.getSize() > maxSize) {
            throw new IllegalArgumentException(String.format("File size (%d bytes) exceeds maximum permitted limit (%d MB)",
                    file.getSize(), (maxSize / (1024 * 1024))));
        }
    }

    private String detectContentType(MultipartFile file, String sanitizedFilename) {
        String clientType = file.getContentType();
        String guessedType = URLConnection.guessContentTypeFromName(sanitizedFilename);

        if (clientType != null && !clientType.isBlank() && !clientType.equalsIgnoreCase(MediaType.APPLICATION_OCTET_STREAM_VALUE)) {
            return clientType.toLowerCase();
        }

        if (guessedType != null && !guessedType.isBlank()) {
            return guessedType.toLowerCase();
        }

        return MediaType.APPLICATION_OCTET_STREAM_VALUE;
    }

    private String generateObjectKey(FileCategory category, Long salonId, String fileId, String extension) {
        LocalDate now = LocalDate.now();
        String catFolder = (category != null ? category.name().toLowerCase() : "misc");
        String salonFolder = (salonId != null ? "salon_" + salonId : "global");
        String ext = (extension != null && !extension.isBlank()) ? "." + extension : "";

        return String.format("%s/%s/%d/%02d/%s%s",
                catFolder, salonFolder, now.getYear(), now.getMonthValue(), fileId, ext);
    }

    private String sanitizeFilename(String filename) {
        if (filename == null) return "unknown";
        // Strip path traversal characters
        String clean = filename.replace("\\", "/");
        int lastSlash = clean.lastIndexOf('/');
        if (lastSlash >= 0) {
            clean = clean.substring(lastSlash + 1);
        }
        return clean.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private String extractExtension(String filename) {
        if (filename == null || !filename.contains(".")) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        String ext = filename.substring(dot + 1).toLowerCase();
        return ext.replaceAll("[^a-z0-9]", "");
    }

    private void verifyUserModificationPermission(User targetUser, UserPrincipal principal) {
        if (principal == null) {
            throw new AccessDeniedException("Authentication required to modify profile avatar");
        }

        boolean isSelf = targetUser.getUserId().equals(principal.getUserId());
        boolean isAdmin = principal.getAuthorities().stream().anyMatch(a ->
                a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("ADMIN"));
        boolean isManager = principal.getAuthorities().stream().anyMatch(a ->
                a.getAuthority().equals("ROLE_MANAGER") || a.getAuthority().equals("MANAGER"));

        if (isSelf || isAdmin) {
            return;
        }

        if (isManager) {
            // Manager can modify users in their own salon
            if (targetUser.getSalon() != null && principal.getSalonId() != null
                    && targetUser.getSalon().getSalonId().equals(principal.getSalonId())) {
                return;
            }
        }

        throw new AccessDeniedException("You do not have permission to modify this user's avatar");
    }

    private void verifyFileAccessPermission(StoredFile file, UserPrincipal principal) {
        if (principal == null) {
            throw new AccessDeniedException("Authentication required to access private file");
        }

        boolean isAdmin = principal.getAuthorities().stream().anyMatch(a ->
                a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("ADMIN"));
        if (isAdmin) {
            return;
        }

        // Owner check
        if (file.getUploadedByUserId() != null && file.getUploadedByUserId().equals(principal.getUserId())) {
            return;
        }

        // Salon boundary check
        if (file.getSalonId() != null && file.getSalonId().equals(principal.getSalonId())) {
            return;
        }

        throw new AccessDeniedException("You do not have permission to access this private file");
    }
}

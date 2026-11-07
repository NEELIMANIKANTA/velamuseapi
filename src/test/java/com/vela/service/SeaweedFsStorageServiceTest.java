package com.vela.service;

import com.vela.entity.FileCategory;
import com.vela.entity.Role;
import com.vela.entity.StoredFile;
import com.vela.entity.User;
import com.vela.model.response.FileUploadResponse;
import com.vela.model.response.UserResponse;
import com.vela.repository.StoredFileRepository;
import com.vela.repository.UserRepository;
import com.vela.security.UserPrincipal;
import com.vela.service.impl.SeaweedFsStorageServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SeaweedFsStorageServiceTest {

    @Mock
    private S3Client s3Client;

    @Mock
    private StoredFileRepository storedFileRepository;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private SeaweedFsStorageServiceImpl storageService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(storageService, "bucketName", "esms-documents");
        ReflectionTestUtils.setField(storageService, "autoCreateBucket", false);
    }

    @Test
    void uploadFile_SuccessfulImageUpload() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "sample_photo.jpg",
                "image/jpeg",
                "dummy image content".getBytes(StandardCharsets.UTF_8)
        );

        User user = User.builder().userId(10L).email("admin@velamuse.com").roles(Set.of(Role.ROLE_ADMIN)).build();
        UserPrincipal principal = new UserPrincipal(user);

        when(storedFileRepository.save(any(StoredFile.class))).thenAnswer(invocation -> {
            StoredFile sf = invocation.getArgument(0);
            sf.setId(1L);
            return sf;
        });

        FileUploadResponse response = storageService.uploadFile(file, FileCategory.AVATAR, true, principal);

        assertNotNull(response);
        assertNotNull(response.getFileId());
        assertTrue(response.getUrl().startsWith("/api/v1/storage/"));
        assertEquals("sample_photo.jpg", response.getOriginalFilename());
        assertEquals("image/jpeg", response.getContentType());
        assertTrue(response.isPublic());

        verify(s3Client, times(1)).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        verify(storedFileRepository, times(1)).save(any(StoredFile.class));
    }

    @Test
    void uploadUserAvatar_ReplacesOldAvatarSafely() {
        User user = User.builder()
                .userId(5L)
                .email("stylist@velamuse.com")
                .fullName("Stylist User")
                .avatarUrl("/api/v1/storage/oldfile123")
                .roles(Set.of(Role.ROLE_STYLIST))
                .build();
        UserPrincipal principal = new UserPrincipal(user);

        StoredFile oldStoredFile = StoredFile.builder()
                .fileId("oldfile123")
                .bucketName("esms-documents")
                .objectKey("avatars/global/2026/09/oldfile123.jpg")
                .build();

        MockMultipartFile newAvatar = new MockMultipartFile(
                "file",
                "new_avatar.png",
                "image/png",
                "new avatar image bytes".getBytes(StandardCharsets.UTF_8)
        );

        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        when(storedFileRepository.save(any(StoredFile.class))).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(storedFileRepository.findByFileId("oldfile123")).thenReturn(Optional.of(oldStoredFile));

        UserResponse updatedResponse = storageService.uploadUserAvatar(5L, newAvatar, principal);

        assertNotNull(updatedResponse);
        assertTrue(updatedResponse.getAvatarUrl().startsWith("/api/v1/storage/"));
        assertNotEquals("/api/v1/storage/oldfile123", updatedResponse.getAvatarUrl());

        // Verify new object uploaded
        verify(s3Client, times(1)).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        // Verify old object deleted from S3
        verify(s3Client, times(1)).deleteObject(any(DeleteObjectRequest.class));
        verify(storedFileRepository, times(1)).delete(oldStoredFile);
    }

    @Test
    void uploadAvatar_ExcessiveSizeThrowsException() {
        byte[] largeBytes = new byte[6 * 1024 * 1024]; // 6MB > 5MB limit
        MockMultipartFile largeFile = new MockMultipartFile(
                "file", "large.png", "image/png", largeBytes
        );

        User user = User.builder().userId(1L).email("user@test.com").roles(Set.of(Role.ROLE_CLIENT)).build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));

        UserPrincipal principal = new UserPrincipal(user);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                storageService.uploadUserAvatar(1L, largeFile, principal));

        assertTrue(ex.getMessage().contains("exceed"));
        verifyNoInteractions(s3Client);
    }

    @Test
    void serveFile_PublicFileServedWithoutAuth() {
        StoredFile publicFile = StoredFile.builder()
                .fileId("pub123")
                .bucketName("esms-documents")
                .objectKey("avatars/global/2026/10/pub123.jpg")
                .contentType("image/jpeg")
                .fileSize(100L)
                .isPublic(true)
                .build();

        when(storedFileRepository.findByFileId("pub123")).thenReturn(Optional.of(publicFile));

        GetObjectResponse getResponse = GetObjectResponse.builder().contentType("image/jpeg").contentLength(100L).build();
        ResponseInputStream<GetObjectResponse> s3Stream = new ResponseInputStream<>(getResponse, new ByteArrayInputStream(new byte[100]));
        when(s3Client.getObject(any(GetObjectRequest.class))).thenReturn(s3Stream);

        ResponseEntity<Resource> response = storageService.serveFile("pub123", false, null);

        assertNotNull(response);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("image/jpeg", response.getHeaders().getContentType().toString());
    }

    @Test
    void serveFile_PrivateFileDeniesUnauthorizedCrossSalonAccess() {
        StoredFile privateFile = StoredFile.builder()
                .fileId("priv123")
                .bucketName("esms-documents")
                .objectKey("documents/salon_1/2026/10/priv123.pdf")
                .contentType("application/pdf")
                .fileSize(500L)
                .isPublic(false)
                .salonId(1L) // Salon #1
                .uploadedByUserId(99L)
                .build();

        when(storedFileRepository.findByFileId("priv123")).thenReturn(Optional.of(privateFile));

        // Requesting user is from Salon #2 and not admin
        User salon2User = User.builder().userId(20L).roles(Set.of(Role.ROLE_STYLIST)).build();
        UserPrincipal principalSalon2 = new UserPrincipal(salon2User);

        assertThrows(AccessDeniedException.class, () ->
                storageService.serveFile("priv123", false, principalSalon2));

        verify(s3Client, never()).getObject(any(GetObjectRequest.class));
    }

    @Test
    void deleteFile_RemovesFromS3AndDatabase() {
        StoredFile file = StoredFile.builder()
                .fileId("del123")
                .bucketName("esms-documents")
                .objectKey("documents/salon_1/2026/10/del123.pdf")
                .isPublic(true)
                .uploadedByUserId(10L)
                .build();

        when(storedFileRepository.findByFileId("del123")).thenReturn(Optional.of(file));

        User user = User.builder().userId(10L).roles(Set.of(Role.ROLE_CLIENT)).build();
        UserPrincipal principal = new UserPrincipal(user);

        storageService.deleteFile("del123", principal);

        verify(s3Client, times(1)).deleteObject(any(DeleteObjectRequest.class));
        verify(storedFileRepository, times(1)).delete(file);
    }
}

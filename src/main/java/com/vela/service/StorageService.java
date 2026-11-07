package com.vela.service;

import com.vela.entity.FileCategory;
import com.vela.entity.StoredFile;
import com.vela.model.response.FileUploadResponse;
import com.vela.model.response.UserResponse;
import com.vela.security.UserPrincipal;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;

public interface StorageService {

    FileUploadResponse uploadFile(MultipartFile file, FileCategory category, boolean isPublic, UserPrincipal principal);

    UserResponse uploadUserAvatar(Long targetUserId, MultipartFile file, UserPrincipal principal);

    UserResponse removeUserAvatar(Long targetUserId, UserPrincipal principal);

    ResponseEntity<Resource> serveFile(String fileId, boolean download, UserPrincipal principal);

    void deleteFile(String fileId, UserPrincipal principal);
}

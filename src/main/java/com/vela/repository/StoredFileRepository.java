package com.vela.repository;

import com.vela.entity.FileCategory;
import com.vela.entity.StoredFile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface StoredFileRepository extends JpaRepository<StoredFile, Long> {

    Optional<StoredFile> findByFileId(String fileId);

    Optional<StoredFile> findByObjectKey(String objectKey);

    List<StoredFile> findByUploadedByUserIdAndFileCategory(Long userId, FileCategory category);

    List<StoredFile> findBySalonIdAndFileCategory(Long salonId, FileCategory category);
}

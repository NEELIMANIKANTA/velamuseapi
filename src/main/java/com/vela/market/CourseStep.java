package com.vela.market;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** One numbered step of a course: a video, files (PDFs, slides, pictures), written instructions, or a mix. */
@Entity
@Table(name = "market_course_steps")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CourseStep {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "course_id", nullable = false)
    private Long courseId;

    @Column(nullable = false)
    private Integer position;

    @Column(nullable = false, length = 150)
    private String title;

    /** Written instructions or notes. */
    @Column(length = 4000)
    private String body;

    @Column(name = "video_id", length = 36)
    private String videoId;

    /** Comma-separated COURSE_FILE media ids. */
    @Column(name = "file_ids", length = 400)
    private String fileIds;

    /** Anyone browsing can open this step before getting the course. */
    @Builder.Default
    private Boolean preview = false;

    public java.util.List<String> fileIdList() {
        if (fileIds == null || fileIds.isBlank()) return java.util.List.of();
        return java.util.Arrays.stream(fileIds.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}

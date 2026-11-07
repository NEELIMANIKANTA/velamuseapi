package com.vela.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

import java.net.URI;

@Slf4j
@Configuration
public class SeaweedFsConfig {

    @Value("${seaweedfs.s3.endpoint:http://127.0.0.1:8333}")
    private String endpoint;

    @Value("${seaweedfs.s3.region:us-east-1}")
    private String region;

    @Value("${seaweedfs.s3.access-key:}")
    private String accessKey;

    @Value("${seaweedfs.s3.secret-key:}")
    private String secretKey;

    @Value("${seaweedfs.s3.path-style-access:true}")
    private boolean pathStyleAccess;

    @Bean
    public S3Client s3Client() {
        log.info("Configuring SeaweedFS S3Client with endpoint: {}, region: {}, pathStyleAccess: {}",
                endpoint, region, pathStyleAccess);

        String safeAccessKey = (accessKey != null && !accessKey.isBlank()) ? accessKey.trim() : "seaweedfs-dummy-key";
        String safeSecretKey = (secretKey != null && !secretKey.isBlank()) ? secretKey.trim() : "seaweedfs-dummy-secret";

        return S3Client.builder()
                .endpointOverride(URI.create(endpoint.trim()))
                .region(Region.of(region.trim()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(safeAccessKey, safeSecretKey)
                ))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(pathStyleAccess)
                        .build())
                .build();
    }
}

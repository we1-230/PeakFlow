package com.zhou.peakflow.utils;

import com.aliyun.oss.*;
import com.aliyun.oss.common.auth.DefaultCredentialProvider;
import com.aliyun.oss.model.PutObjectRequest;
import com.zhou.peakflow.config.OssProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

@Slf4j
@Component
@RequiredArgsConstructor
public class AliOssUtil {
    private final OssProperties ossProperties;

    @Value("${app.upload.local-dir:./uploads}")
    private String localDir;

    @Value("${app.upload.public-base-url:}")
    private String publicBaseUrl;

    public String uploadFile(String objectName, InputStream in) throws Exception {
        if (!StringUtils.hasText(ossProperties.getAccessKeyId())) {
            return saveToLocal(objectName, in);
        }
        return uploadToOss(objectName, in);
    }

    private String uploadToOss(String objectName, InputStream in) throws Exception {
        log.info("开始上传文件到OSS，objectName={}", objectName);

        String url = "";

        OSS ossClient = OSSClientBuilder.create()
                .endpoint(ossProperties.getEndpoint())
                .credentialsProvider(new DefaultCredentialProvider(
                        ossProperties.getAccessKeyId(),
                        ossProperties.getAccessKeySecret()))
                .region(ossProperties.getRegion())
                .build();

        try {
            PutObjectRequest putObjectRequest = new PutObjectRequest(
                    ossProperties.getBucketName(),
                    objectName,
                    in);

            ossClient.putObject(putObjectRequest);
            url = "https://" + ossProperties.getBucketName() + "." +
                    ossProperties.getEndpoint() + "/" + objectName;

            log.info("文件上传成功，url={}", url);
        } catch (OSSException oe) {
            log.error("OSS上传失败: {}", oe.getErrorMessage());
            throw new Exception("OSS上传失败: " + oe.getErrorMessage());
        } catch (ClientException ce) {
            log.error("OSS客户端异常: {}", ce.getMessage());
            throw new Exception("OSS客户端异常: " + ce.getMessage());
        } finally {
            if (ossClient != null) {
                ossClient.shutdown();
                log.debug("OSS客户端已关闭");
            }
        }
        return url;
    }

    private String saveToLocal(String objectName, InputStream in) throws Exception {
        Path dir = Paths.get(localDir).toAbsolutePath().normalize();

        Path target = dir.resolve(Paths.get(objectName).getFileName().toString());

        Files.createDirectories(dir);
        Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);

        String path = "/uploads/" + target.getFileName();
        String url = StringUtils.hasText(publicBaseUrl)
                ? trimTrailingSlash(publicBaseUrl) + path
                : path;
        log.info("未配置 OSS 凭证，已降级保存到本地：{} → {}", target, url);
        return url;
    }

    private String trimTrailingSlash(String base) {
        String trimmed = base.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}

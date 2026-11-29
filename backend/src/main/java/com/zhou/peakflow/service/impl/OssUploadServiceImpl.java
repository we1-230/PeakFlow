package com.zhou.peakflow.service.impl;

import com.zhou.peakflow.exception.BusinessException;
import com.zhou.peakflow.service.OssUploadService;
import com.zhou.peakflow.utils.AliOssUtil;
import com.zhou.peakflow.utils.ImageCompressor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class OssUploadServiceImpl implements OssUploadService {
    private final AliOssUtil aliOssUtil;

    private static final long MAX_FILE_SIZE = 5 * 1024 * 1024;

    private static final String[] ALLOWED_EXTENSIONS = {".jpg", ".jpeg", ".png", ".gif", ".webp"};

    private static final int IMAGE_MAX_EDGE = ImageCompressor.MAX_EDGE_AVATAR;

    @Override
    public String uploadImage(MultipartFile file) {
        log.info("开始上传图片，文件大小={} bytes", file.getSize());

        if (file == null || file.isEmpty()) {
            log.warn("图片上传失败：文件为空");
            throw new BusinessException("文件不能为空");
        }

        String originFilename = file.getOriginalFilename();
        if (originFilename == null || originFilename.isEmpty()) {
            log.warn("图片上传失败：文件名为空");
            throw new BusinessException("文件名不能为空");
        }

        long fileSize = file.getSize();
        if (fileSize > MAX_FILE_SIZE) {
            log.warn("图片上传失败：文件大小超限，size={} bytes", fileSize);
            throw new BusinessException("文件大小不能超过5MB");
        }

        if (!isValidImageType(originFilename)) {
            log.warn("图片上传失败：文件类型不支持，filename={}", originFilename);
            throw new BusinessException("仅支持jpg/jpeg/png/gif/webp格式的图片文件");
        }

        String extension = originFilename.substring(originFilename.lastIndexOf(".")).toLowerCase();

        byte[] rawBytes;
        try {
            rawBytes = file.getBytes();
        } catch (IOException e) {
            log.error("图片上传失败：读取文件异常", e);
            throw new BusinessException("文件读取失败");
        }

        ImageCompressor.Result compressed =
                ImageCompressor.compress(rawBytes, extension, IMAGE_MAX_EDGE);

        String finalExtension = compressed.changed ? compressed.extension : extension;
        String filename = UUID.randomUUID().toString() + finalExtension;

        log.info("图片处理：原始 {} bytes → 上传 {} bytes，changed={}，尺寸={}x{}",
                rawBytes.length, compressed.bytes.length, compressed.changed,
                compressed.width, compressed.height);

        String url;
        try (InputStream in = new ByteArrayInputStream(compressed.bytes)) {
            url = aliOssUtil.uploadFile(filename, in);
            log.debug("文件上传OSS成功，filename={}, url={}", filename, url);
        } catch (Exception e) {
            log.error("图片上传失败：文件上传异常", e);
            throw new BusinessException("文件上传失败");
        }

        log.info("图片上传成功，url={}", url);
        return url;
    }

    private boolean isValidImageType(String filename) {
        if (filename == null) {
            return false;
        }
        String lowerCaseFilename = filename.toLowerCase();
        for (String ext : ALLOWED_EXTENSIONS) {
            if (lowerCaseFilename.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }
}

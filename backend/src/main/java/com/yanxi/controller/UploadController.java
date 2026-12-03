package com.yanxi.controller;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import com.yanxi.dto.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.util.UUID;

/**
 * 图片上传/删除。
 * <p>
 * 相对原版改了两点：
 * <ol>
 *   <li>上传目录从 {@code SystemConstants} 里的硬编码常量改为配置文件注入，
 *       原值是 {@code D:\lesson\nginx-1.18.0\...}，本机实际路径不同，会导致图片
 *       保存到不存在的目录、页面全部 404。</li>
 *   <li>删除接口补了路径穿越校验：原实现直接把前端传来的 filename 拼到目录后面
 *       删除文件，传 {@code ../../../xxx} 就能删掉磁盘上的任意文件。</li>
 * </ol>
 *
 * @author 李石
 */
@Slf4j
@RestController
@RequestMapping("upload")
public class UploadController {

    @Value("${hmdp.image-upload-dir}")
    private String imageUploadDir;

    /**
     * 图片访问路径前缀。
     * <p>
     * 文件实际保存在 {@code imageUploadDir}（配置值 = hmdp/imgs）下，而
     * {@link #createNewFileName} 返回的是 {@code /blogs/...} —— 少了 {@code /imgs} 这一层。
     * 直接返回会让前端拿到访问不到的路径（表现为动态配图全部裂图）。
     * 补上前缀后，与 tb_moment.images 里已有的 {@code /imgs/blogs/...} 格式也保持一致。
     */
    private static final String IMG_URL_PREFIX = "/imgs";

    @PostMapping("blog")
    public Result uploadImage(@RequestParam("file") MultipartFile image) {
        try {
            // 获取原始文件名称
            String originalFilename = image.getOriginalFilename();
            // 生成新文件名
            String fileName = createNewFileName(originalFilename);
            // 保存文件
            image.transferTo(new File(imageUploadDir, fileName));
            // 返回结果
            log.debug("文件上传成功，{}", fileName);
            return Result.ok(IMG_URL_PREFIX + fileName);
        } catch (IOException e) {
            throw new RuntimeException("文件上传失败", e);
        }
    }

    @GetMapping("/blog/delete")
    public Result deleteMomentImg(@RequestParam("name") String filename) {
        // 前端传回来的是带 /imgs 前缀的访问路径，这里还原成相对上传目录的文件名
        String relative = filename != null && filename.startsWith(IMG_URL_PREFIX)
                ? filename.substring(IMG_URL_PREFIX.length()) : filename;
        File rootDir = new File(imageUploadDir);
        File file = new File(rootDir, relative);

        // 路径穿越防护：校验规范化后的真实路径必须仍在上传根目录之内。
        // 缺少这一步时，filename 传 "../../../../Windows/System32/xxx" 就能删任意文件。
        try {
            String rootPath = rootDir.getCanonicalPath();
            String filePath = file.getCanonicalPath();
            if (!filePath.startsWith(rootPath)) {
                log.warn("非法的文件删除请求：{}", filename);
                return Result.fail("错误的文件名称");
            }
        } catch (IOException e) {
            return Result.fail("错误的文件名称");
        }

        if (file.isDirectory()) {
            return Result.fail("错误的文件名称");
        }
        FileUtil.del(file);
        return Result.ok();
    }

    private String createNewFileName(String originalFilename) {
        // 获取后缀
        String suffix = StrUtil.subAfter(originalFilename, ".", true);
        // 生成目录
        String name = UUID.randomUUID().toString();
        int hash = name.hashCode();
        int d1 = hash & 0xF;
        int d2 = (hash >> 4) & 0xF;
        // 判断目录是否存在
        File dir = new File(imageUploadDir, StrUtil.format("/blogs/{}/{}", d1, d2));
        if (!dir.exists()) {
            dir.mkdirs();
        }
        // 生成文件名
        return StrUtil.format("/blogs/{}/{}/{}.{}", d1, d2, name, suffix);
    }
}

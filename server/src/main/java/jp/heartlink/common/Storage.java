package jp.heartlink.common;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;

/**
 * 图片存储。会员照片与证件图像放在不同目录、用不同密钥加密。
 * 首版存在服务器磁盘；换成对象存储时只需替换本类的 write/read/delete 三个方法。
 */
@Component
public class Storage {
    public enum Bucket { PHOTOS, IDS, REPORTS }
    private final Path root;
    private final Crypto crypto;

    public Storage(AppProps p, Crypto crypto) {
        this.root = Path.of(p.storageDir()).toAbsolutePath().normalize();
        this.crypto = crypto;
    }

    private Path path(Bucket b, String key) {
        if (!key.matches("[a-z0-9/_-]+")) throw new IllegalArgumentException("bad key");
        return root.resolve(b.name().toLowerCase()).resolve(key + ".bin");
    }

    public void write(Bucket b, String key, byte[] data) {
        try {
            Path p = path(b, key);
            Files.createDirectories(p.getParent());
            Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
            Files.write(tmp, crypto.encFile(data, b == Bucket.IDS));
            Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    public byte[] read(Bucket b, String key) {
        try { return crypto.decFile(Files.readAllBytes(path(b, key)), b == Bucket.IDS); }
        catch (NoSuchFileException e) { throw ApiException.notFound(); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }

    public void delete(Bucket b, String key) {
        if (key == null) return;
        try { Files.deleteIfExists(path(b, key)); } catch (IOException e) { throw new UncheckedIOException(e); }
    }
}

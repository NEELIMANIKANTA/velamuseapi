package com.vela.academy;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.*;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.*;

/** Development store: videos in a local folder ({@code vela.video.store=local}). */
@Component
@ConditionalOnProperty(name = "vela.video.store", havingValue = "local")
public class LocalVideoStore implements VideoStore {

    private final Path root;

    public LocalVideoStore(@Value("${vela.video.local-dir:./video-store}") String dir) throws IOException {
        this.root = Paths.get(dir).toAbsolutePath().normalize();
        Files.createDirectories(root);
    }

    private Path path(String key) {
        Path p = root.resolve(key).normalize();
        if (!p.startsWith(root)) throw new IllegalArgumentException("Bad video key");
        return p;
    }

    @Override
    public void put(String key, InputStream data, long size, String contentType) throws IOException {
        Path p = path(key);
        Files.createDirectories(p.getParent());
        Files.copy(data, p, StandardCopyOption.REPLACE_EXISTING);
    }

    @Override
    public InputStream open(String key, long start, long endInclusive) throws IOException {
        FileChannel ch = FileChannel.open(path(key), StandardOpenOption.READ);
        ch.position(start);
        InputStream in = Channels.newInputStream(ch);
        return new FilterInputStream(in) {
            long left = endInclusive - start + 1;

            @Override
            public int read() throws IOException {
                if (left <= 0) return -1;
                int b = super.read();
                if (b >= 0) left--;
                return b;
            }

            @Override
            public int read(byte[] buf, int off, int len) throws IOException {
                if (left <= 0) return -1;
                int n = super.read(buf, off, (int) Math.min(len, left));
                if (n > 0) left -= n;
                return n;
            }
        };
    }

    @Override
    public void delete(String key) {
        try {
            Files.deleteIfExists(path(key));
        } catch (IOException ignored) {
            // best effort
        }
    }

    @Override
    public String describe() {
        return "local folder " + root;
    }
}

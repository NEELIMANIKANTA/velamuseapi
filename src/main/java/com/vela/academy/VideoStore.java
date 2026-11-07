package com.vela.academy;

import java.io.IOException;
import java.io.InputStream;

/**
 * Where academy videos live. Production: SeaweedFS (S3 API). Development: a local folder
 * ({@code vela.video.store=local}), so the whole flow works without SeaweedFS installed.
 */
public interface VideoStore {

    void put(String key, InputStream data, long size, String contentType) throws IOException;

    /** Bytes {@code start}..{@code endInclusive} of the object (for HTTP Range / seeking). */
    InputStream open(String key, long start, long endInclusive) throws IOException;

    void delete(String key);

    /** Short name for logs and the admin status card. */
    String describe();
}

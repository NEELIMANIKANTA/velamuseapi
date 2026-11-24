package com.vela.service.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Which studio photo links are kept. */
class StudioPhotoTest {

    @Test
    void keepsUploadedPhotosAndHttpsLinks() {
        String uploaded = "/catalog/images/123e4567-e89b-12d3-a456-426614174000";
        assertEquals(uploaded, SalonServiceImpl.studioPhoto(" " + uploaded + " "));
        assertEquals("https://example.test/salon.jpg", SalonServiceImpl.studioPhoto("https://example.test/salon.jpg"));
    }

    @Test
    void blankRemovesAndOtherLinksAreRefused() {
        assertNull(SalonServiceImpl.studioPhoto(""));
        assertNull(SalonServiceImpl.studioPhoto(null));
        assertThrows(IllegalArgumentException.class, () -> SalonServiceImpl.studioPhoto("http://example.test/x.jpg"));
        assertThrows(IllegalArgumentException.class, () -> SalonServiceImpl.studioPhoto("C:/photos/salon.jpg"));
    }
}

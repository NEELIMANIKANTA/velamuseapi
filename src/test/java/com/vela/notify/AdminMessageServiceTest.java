package com.vela.notify;

import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Who gets an admin message, and what the admin may send. */
class AdminMessageServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final Notifier notifier = mock(Notifier.class);
    private final PushTokenRepository tokens = mock(PushTokenRepository.class);
    private AdminMessageService service;

    private static User user(long id, Long salonId, Role... roles) {
        User u = User.builder().userId(id).roles(Set.of(roles)).active(true).build();
        if (salonId != null) {
            Salon s = new Salon();
            s.setSalonId(salonId);
            u.setSalon(s);
        }
        return u;
    }

    @BeforeEach
    void setUp() {
        service = new AdminMessageService(users, notifier, tokens);
        ReflectionTestUtils.setField(service, "publicUrl", "https://api.example.test/");
        User gone = user(5, 1L, Role.ROLE_CLIENT);
        gone.setDeletedAt(LocalDateTime.now());
        User off = user(6, 1L, Role.ROLE_CLIENT);
        off.setActive(false);
        when(users.findAll()).thenReturn(List.of(
                user(1, 1L, Role.ROLE_CLIENT),
                user(2, 2L, Role.ROLE_CLIENT),
                user(3, 1L, Role.ROLE_STYLIST),
                user(4, null, Role.ROLE_ADMIN),
                gone, off));
    }

    @Test
    void picksPeopleByGroupAndSalon() {
        assertEquals(List.of(1L, 2L, 3L, 4L), service.recipients(AdminMessageService.Audience.EVERYONE, null));
        assertEquals(List.of(1L, 2L), service.recipients(AdminMessageService.Audience.CLIENTS, null));
        assertEquals(List.of(3L, 4L), service.recipients(AdminMessageService.Audience.STAFF, null));
        assertEquals(List.of(1L), service.recipients(AdminMessageService.Audience.CLIENTS, 1L));
    }

    @Test
    void sendsToInboxAndPhonesWithAFullPictureLink() {
        when(tokens.countByUserIdIn(any())).thenReturn(1L);
        String img = "/catalog/images/123e4567-e89b-12d3-a456-426614174000";
        var out = service.send(new AdminMessageService.Request("Offer", "20% off", img, "clients", null), 4L);
        assertEquals(2, out.get("people"));
        assertEquals(1L, out.get("phones"));
        verify(notifier).inbox(eq(1L), eq("MESSAGE"), eq("Offer"), eq("20% off"), eq(""), eq(img),
                eq("https://api.example.test/api/v1" + img));
    }

    @Test
    void refusesMissingTitleAndOutsidePictures() {
        assertThrows(IllegalArgumentException.class,
                () -> service.send(new AdminMessageService.Request(" ", "x", null, "EVERYONE", null), 4L));
        assertThrows(IllegalArgumentException.class,
                () -> service.send(new AdminMessageService.Request("Hi", "x", "https://evil.example/x.png", "EVERYONE", null), 4L));
        assertThrows(IllegalArgumentException.class,
                () -> service.send(new AdminMessageService.Request("Hi", "x", null, "NOBODY", null), 4L));
        verifyNoInteractions(notifier);
    }
}

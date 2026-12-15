package com.vela.marketing;

import com.vela.mail.EmailService;
import com.vela.model.response.ApiResponse;
import com.vela.security.AccessRules;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Marketing: a business's campaigns, automatic messages and sending keys (staff with "Run marketing", or the admin
 * with ?salonId=), the Vela Muse default text and WhatsApp keys (admin), clients' own choices, and the public
 * unsubscribe and email-open links.
 */
@RestController
@RequiredArgsConstructor
public class MarketingController {

    private static final byte[] PIXEL = Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7");

    private final MarketingService marketing;
    private final ProviderService providers;
    private final AccessRules access;

    private static <T> ResponseEntity<ApiResponse<T>> ok(T data, String msg) {
        return ResponseEntity.ok(ApiResponse.ok(data, msg));
    }

    static Channel textChannel(String c) {
        Channel ch;
        try {
            ch = Channel.valueOf(c.toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Choose texts or WhatsApp");
        }
        ProviderService.requireTextChannel(ch);
        return ch;
    }

    public record ToInput(String to) {
    }

    // ---------------------------------------------------------------- a business's marketing

    @GetMapping("/api/v1/marketing/overview")
    public ResponseEntity<ApiResponse<Map<String, Object>>> overview(@RequestParam(value = "salonId", required = false) Long salonId) {
        return ok(marketing.overview(salonId), "Marketing");
    }

    @GetMapping("/api/v1/marketing/audience")
    public ResponseEntity<ApiResponse<Map<String, Object>>> audience(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                    @RequestParam(value = "audience", required = false) String audience,
                                                                    @RequestParam(value = "weeks", required = false) Integer weeks,
                                                                    @RequestParam(value = "serviceId", required = false) Long serviceId) {
        return ok(marketing.audiencePreview(salonId, audience, weeks, serviceId), "Audience");
    }

    @GetMapping("/api/v1/marketing/services")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> services(@RequestParam(value = "salonId", required = false) Long salonId) {
        return ok(marketing.servicesFor(salonId), "Services");
    }

    @GetMapping("/api/v1/marketing/campaigns")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> list(@RequestParam(value = "salonId", required = false) Long salonId) {
        return ok(marketing.list(salonId), "Campaigns");
    }

    @PostMapping("/api/v1/marketing/campaigns")
    public ResponseEntity<ApiResponse<Map<String, Object>>> create(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                  @RequestBody MarketingService.CampaignInput in) {
        return ok(marketing.create(salonId, in), "Campaign saved");
    }

    @GetMapping("/api/v1/marketing/campaigns/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> get(@RequestParam(value = "salonId", required = false) Long salonId,
                                                               @PathVariable("id") Long id) {
        return ok(marketing.get(salonId, id), "Campaign");
    }

    @PutMapping("/api/v1/marketing/campaigns/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> update(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                  @PathVariable("id") Long id, @RequestBody MarketingService.CampaignInput in) {
        return ok(marketing.update(salonId, id, in), "Campaign saved");
    }

    @DeleteMapping("/api/v1/marketing/campaigns/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> delete(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                  @PathVariable("id") Long id) {
        return ok(marketing.delete(salonId, id), "Campaign deleted");
    }

    @PostMapping("/api/v1/marketing/campaigns/{id}/copy")
    public ResponseEntity<ApiResponse<Map<String, Object>>> copy(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                @PathVariable("id") Long id) {
        return ok(marketing.copy(salonId, id), "Copy made");
    }

    @PostMapping("/api/v1/marketing/campaigns/{id}/send")
    public ResponseEntity<ApiResponse<Map<String, Object>>> send(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                @PathVariable("id") Long id,
                                                                @RequestBody(required = false) MarketingService.SendInput in) {
        return ok(marketing.send(salonId, id, in), in != null && in.sendAt() != null && !in.sendAt().isBlank() ? "Scheduled" : "Sending");
    }

    @PostMapping("/api/v1/marketing/campaigns/{id}/cancel")
    public ResponseEntity<ApiResponse<Map<String, Object>>> cancel(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                  @PathVariable("id") Long id) {
        return ok(marketing.cancel(salonId, id), "Stopped");
    }

    @PostMapping("/api/v1/marketing/campaigns/{id}/test")
    public ResponseEntity<ApiResponse<Map<String, Object>>> test(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                @PathVariable("id") Long id,
                                                                @RequestBody(required = false) MarketingService.TestInput in) {
        return ok(marketing.test(salonId, id, in), "Test");
    }

    @GetMapping("/api/v1/marketing/campaigns/{id}/recipients")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> recipients(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                            @PathVariable("id") Long id,
                                                                            @RequestParam(value = "status", required = false) String status) {
        return ok(marketing.recipientList(salonId, id, status), "Recipients");
    }

    @GetMapping("/api/v1/marketing/automations")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> automations(@RequestParam(value = "salonId", required = false) Long salonId) {
        return ok(marketing.automationList(salonId), "Automatic messages");
    }

    @PutMapping("/api/v1/marketing/automations/{kind}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveAutomation(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                          @PathVariable("kind") String kind,
                                                                          @RequestBody MarketingService.AutomationInput in) {
        return ok(marketing.saveAutomation(salonId, kind, in), "Saved");
    }

    @PostMapping("/api/v1/marketing/automations/{kind}/test")
    public ResponseEntity<ApiResponse<Map<String, Object>>> testAutomation(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                          @PathVariable("kind") String kind,
                                                                          @RequestBody(required = false) MarketingService.TestInput in) {
        return ok(marketing.testAutomation(salonId, kind, in), "Test");
    }

    @GetMapping("/api/v1/marketing/automations/{kind}/recipients")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> automationRecipients(
            @RequestParam(value = "salonId", required = false) Long salonId, @PathVariable("kind") String kind,
            @RequestParam(value = "status", required = false) String status) {
        return ok(marketing.automationRecipients(salonId, kind, status), "Recipients");
    }

    // ---------------------------------------------------------------- a business's sending keys

    @GetMapping("/api/v1/marketing/channels")
    public ResponseEntity<ApiResponse<Map<String, Object>>> channels(@RequestParam(value = "salonId", required = false) Long salonId) {
        return ok(marketing.channels(salonId), "Channels");
    }

    @PutMapping("/api/v1/marketing/channels/email")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveEmail(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                     @RequestBody EmailService.SettingsInput in) {
        return ok(marketing.saveEmail(salonId, in), "Email settings saved");
    }

    @DeleteMapping("/api/v1/marketing/channels/email")
    public ResponseEntity<ApiResponse<Map<String, Object>>> removeEmail(@RequestParam(value = "salonId", required = false) Long salonId) {
        return ok(marketing.removeEmail(salonId), "Now using the Vela Muse email");
    }

    @PostMapping("/api/v1/marketing/channels/email/test")
    public ResponseEntity<ApiResponse<Map<String, Object>>> testEmail(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                     @RequestBody ToInput in) {
        return ok(marketing.testEmail(salonId, in == null ? null : in.to()), "Test email");
    }

    @PutMapping("/api/v1/marketing/channels/{channel}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveProvider(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                        @PathVariable("channel") String channel,
                                                                        @RequestBody ProviderService.Input in) {
        return ok(marketing.saveProvider(salonId, textChannel(channel), in), "Keys saved");
    }

    @DeleteMapping("/api/v1/marketing/channels/{channel}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> removeProvider(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                          @PathVariable("channel") String channel) {
        return ok(marketing.removeProvider(salonId, textChannel(channel)), "Keys removed");
    }

    @PostMapping("/api/v1/marketing/channels/{channel}/test")
    public ResponseEntity<ApiResponse<Map<String, Object>>> testProvider(@RequestParam(value = "salonId", required = false) Long salonId,
                                                                        @PathVariable("channel") String channel,
                                                                        @RequestBody ToInput in) {
        return ok(marketing.testProvider(salonId, textChannel(channel), in == null ? null : in.to()), "Test");
    }

    // ---------------------------------------------------------------- Vela Muse default keys (admin)

    @GetMapping("/api/v1/admin/marketing/channels/{channel}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> defaultView(@PathVariable("channel") String channel) {
        return ok(providers.view(null, textChannel(channel)), "Default keys");
    }

    @PutMapping("/api/v1/admin/marketing/channels/{channel}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> defaultSave(@PathVariable("channel") String channel,
                                                                       @RequestBody ProviderService.Input in) {
        return ok(providers.save(null, textChannel(channel), in), "Default keys saved");
    }

    @DeleteMapping("/api/v1/admin/marketing/channels/{channel}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> defaultRemove(@PathVariable("channel") String channel) {
        return ok(providers.remove(null, textChannel(channel)), "Default keys removed");
    }

    @PostMapping("/api/v1/admin/marketing/channels/{channel}/test")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> defaultTest(@PathVariable("channel") String channel, @RequestBody ToInput in) {
        return ok(providers.test(null, textChannel(channel), in == null ? null : in.to(), null), "Test");
    }

    // ---------------------------------------------------------------- clients' own choices

    @GetMapping("/api/v1/me/marketing")
    public ResponseEntity<ApiResponse<Map<String, Object>>> mine() {
        return ok(marketing.myChoices(access.current().getUserId()), "Offers from businesses");
    }

    @PutMapping("/api/v1/me/marketing/{salonId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> setMine(@PathVariable("salonId") Long salonId,
                                                                   @RequestBody MarketingService.ChoiceInput in) {
        return ok(marketing.setChoice(access.current().getUserId(), salonId, in), "Saved");
    }

    // ---------------------------------------------------------------- unsubscribe and opens (no sign-in)

    @GetMapping("/api/v1/public/marketing/u/{token}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> unsubscribeInfo(@PathVariable("token") String token) {
        return ok(marketing.unsubscribeInfo(token), "Unsubscribe");
    }

    @PostMapping("/api/v1/public/marketing/u/{token}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> unsubscribe(@PathVariable("token") String token,
                                                                       @RequestBody(required = false) MarketingService.UnsubscribeInput in) {
        return ok(marketing.unsubscribe(token, in, "LINK"), "Saved");
    }

    /** The email app's own "Unsubscribe" button (RFC 8058). */
    @PostMapping("/api/v1/public/marketing/u/{token}/one-click")
    public ResponseEntity<String> oneClick(@PathVariable("token") String token) {
        try {
            marketing.unsubscribe(token, null, "ONE_CLICK");
        } catch (IllegalArgumentException ignored) {
            // an unknown link: nothing to do
        }
        return ResponseEntity.ok("Unsubscribed");
    }

    @GetMapping("/api/v1/public/marketing/o/{token}.gif")
    public ResponseEntity<byte[]> open(@PathVariable("token") String token) {
        try {
            marketing.opened(token);
        } catch (RuntimeException ignored) {
            // never break the picture
        }
        return ResponseEntity.ok().contentType(MediaType.IMAGE_GIF).cacheControl(CacheControl.noStore()).body(PIXEL);
    }
}

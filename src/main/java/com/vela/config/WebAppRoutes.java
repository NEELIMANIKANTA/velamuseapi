package com.vela.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * The Flutter web app is built into {@code static/app/} (see scripts/build-web-app.sh) and opened at /app/.
 * Its own routing is hash based, so only the entry page needs mapping.
 */
@Configuration
public class WebAppRoutes implements WebMvcConfigurer {

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addRedirectViewController("/app", "/app/");
        registry.addViewController("/app/").setViewName("forward:/app/index.html");
    }
}

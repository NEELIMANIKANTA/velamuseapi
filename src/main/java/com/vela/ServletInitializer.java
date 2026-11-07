package com.vela;

import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;

import java.util.TimeZone;

public class ServletInitializer extends SpringBootServletInitializer {

	static {
		// Same as VelamuseApplication: store everything in UTC, also when deployed as a WAR.
		TimeZone.setDefault(TimeZone.getTimeZone(VelamuseApplication.STORAGE_TIME_ZONE));
	}

	@Override
	protected SpringApplicationBuilder configure(SpringApplicationBuilder application) {
		return application.sources(VelamuseApplication.class);
	}

}

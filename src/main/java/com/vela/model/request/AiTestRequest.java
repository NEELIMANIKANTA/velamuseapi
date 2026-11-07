package com.vela.model.request;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Admin connection test. A blank apiKey tests the key already stored on the server. */
@Getter
@Setter
@NoArgsConstructor
public class AiTestRequest {
    private String provider;
    private String model;
    private String apiKey;
}

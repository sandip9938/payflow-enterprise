package com.payflow.merchant.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

public record RegisterWebhookRequest(
        @NotBlank(message = "url is required")
        @Size(max = 512, message = "url must not exceed 512 characters")
        String url,

        @NotEmpty(message = "events must not be empty")
        List<@NotBlank String> events
) {
}

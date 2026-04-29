package com.urlshortener.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;

@Data
public class CreateShortUrlRequest {

    @NotBlank(message = "URL must not be blank")
    private String url;

    @Pattern(regexp = "^[a-zA-Z0-9_-]{3,20}$",
             message = "Custom alias must be 3-20 alphanumeric characters (hyphens and underscores allowed)")
    private String customAlias;

    private LocalDate expiryDate;
}

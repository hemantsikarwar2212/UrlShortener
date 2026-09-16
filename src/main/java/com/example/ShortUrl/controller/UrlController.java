package com.example.ShortUrl.controller;

import com.example.ShortUrl.dto.CreateUrlRequest;
import com.example.ShortUrl.dto.CreateUrlResponse;
import com.example.ShortUrl.service.UrlService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

@RestController
@CrossOrigin
public class UrlController {

    private final UrlService urlService;

    @Value("${app.base-url:}")
    private String configuredBaseUrl;

    public UrlController(UrlService urlService) {
        this.urlService = urlService;
    }

    @PostMapping("/api/urls")
    public ResponseEntity<CreateUrlResponse> shortenUrl(@RequestBody CreateUrlRequest request, HttpServletRequest httpRequest) {
        String baseUrl;
        if (configuredBaseUrl != null && !configuredBaseUrl.isBlank()) {
            baseUrl = configuredBaseUrl.trim().replaceAll("/+$", "");
        } else {
            baseUrl = httpRequest.getScheme() + "://" + httpRequest.getServerName();
            int port = httpRequest.getServerPort();
            if (port != 80 && port != 443 && port > 0) {
                baseUrl += ":" + port;
            }
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(urlService.shortenUrl(request, baseUrl));
    }

    @GetMapping("/{shortCode:[a-zA-Z0-9]{1,10}}")
    public ResponseEntity<Void> redirect(@PathVariable String shortCode) {
        String longUrl = urlService.getOriginalUrl(shortCode);
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(longUrl))
                .build();
    }
}

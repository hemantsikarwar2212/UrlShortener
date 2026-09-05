package com.example.ShortUrl;

import com.example.ShortUrl.dto.CreateUrlRequest;
import com.example.ShortUrl.dto.CreateUrlResponse;
import com.example.ShortUrl.entity.UrlMapping;
import com.example.ShortUrl.exception.UrlException.InvalidUrlException;
import com.example.ShortUrl.exception.UrlException.UrlExpiredException;
import com.example.ShortUrl.exception.UrlException.UrlNotFoundException;
import com.example.ShortUrl.generator.SequentialBase62Generator;
import com.example.ShortUrl.repository.UrlRepository;
import com.example.ShortUrl.service.UrlService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class DemoApplicationTests {

    private final SequentialBase62Generator generator = new SequentialBase62Generator();
    private UrlRepository urlRepository;
    private UrlService urlService;

    @BeforeEach
    void setUp() {
        urlRepository = Mockito.mock(UrlRepository.class);
        urlService = new UrlService(urlRepository, generator);
    }

    @Test
    void testBase62Generator() {
        assertEquals("0", generator.generate(0));
        assertEquals("1", generator.generate(1));
        assertEquals("a", generator.generate(10));
        assertEquals("10", generator.generate(62));
    }

    @Test
    void testShortenUrlSuccess() {
        when(urlRepository.getNextSequenceId()).thenReturn(100L);
        when(urlRepository.save(any(UrlMapping.class))).thenAnswer(i -> i.getArgument(0));

        CreateUrlRequest request = new CreateUrlRequest("https://example.com/very/long/url", null);
        CreateUrlResponse response = urlService.shortenUrl(request, "http://localhost:8080");

        assertNotNull(response.getShortCode());
        assertEquals("http://localhost:8080/" + response.getShortCode(), response.getShortUrl());
        assertEquals("https://example.com/very/long/url", response.getOriginalUrl());
    }

    @Test
    void testShortenUrlReusesExisting() {
        UrlMapping existing = UrlMapping.builder()
                .id(5L)
                .shortCode("5")
                .longUrl("https://example.com/existing")
                .createdAt(Instant.now())
                .build();

        when(urlRepository.findByLongUrlAndExpiredAtIsNull("https://example.com/existing"))
                .thenReturn(Optional.of(existing));

        CreateUrlRequest request = new CreateUrlRequest("https://example.com/existing", null);
        CreateUrlResponse response = urlService.shortenUrl(request, "http://localhost:8080");

        assertEquals("5", response.getShortCode());
    }

    @Test
    void testInvalidUrlThrows() {
        CreateUrlRequest request = new CreateUrlRequest("ftp://invalid-url.com", null);
        assertThrows(InvalidUrlException.class, () -> urlService.shortenUrl(request, "http://localhost:8080"));
    }

    @Test
    void testExpiredUrlThrows() {
        UrlMapping expired = UrlMapping.builder()
                .id(1L)
                .shortCode("exp")
                .longUrl("https://example.com")
                .createdAt(Instant.now().minus(2, ChronoUnit.DAYS))
                .expiredAt(Instant.now().minus(1, ChronoUnit.DAYS))
                .build();

        when(urlRepository.findByShortCode("exp")).thenReturn(Optional.of(expired));

        assertThrows(UrlExpiredException.class, () -> urlService.getOriginalUrl("exp"));
    }

    @Test
    void testNotFoundThrows() {
        when(urlRepository.findByShortCode("none")).thenReturn(Optional.empty());
        assertThrows(UrlNotFoundException.class, () -> urlService.getOriginalUrl("none"));
    }
}

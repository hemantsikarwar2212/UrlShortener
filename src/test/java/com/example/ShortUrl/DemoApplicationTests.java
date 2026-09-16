package com.example.ShortUrl;

import com.example.ShortUrl.dto.CreateUrlRequest;
import com.example.ShortUrl.dto.CreateUrlResponse;
import com.example.ShortUrl.entity.UrlMapping;
import com.example.ShortUrl.exception.UrlException.InvalidUrlException;
import com.example.ShortUrl.exception.UrlException.UrlExpiredException;
import com.example.ShortUrl.exception.UrlException.UrlNotFoundException;
import com.example.ShortUrl.generator.FeistelBase62Generator;
import com.example.ShortUrl.generator.SequentialBase62Generator;
import com.example.ShortUrl.repository.UrlRepository;
import com.example.ShortUrl.service.UrlService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class DemoApplicationTests {

    private final FeistelBase62Generator feistelGenerator = new FeistelBase62Generator();
    private final SequentialBase62Generator sequentialGenerator = new SequentialBase62Generator();
    private UrlRepository urlRepository;
    private UrlService urlService;

    @BeforeEach
    void setUp() {
        urlRepository = Mockito.mock(UrlRepository.class);
        urlService = new UrlService(urlRepository, feistelGenerator);
    }

    @Test
    void testFeistelGeneratorInvertibilityAndBijectivity() {
        for (long id = 1; id <= 1000; id++) {
            long permuted = feistelGenerator.permute(id);
            long recovered = feistelGenerator.unpermute(permuted);
            assertEquals(id, recovered, "Feistel permutation must be perfectly reversible for id: " + id);
        }
    }

    @Test
    void testFeistelGeneratorNoCollisions() {
        Set<String> generatedCodes = new HashSet<>();
        for (long id = 1; id <= 2000; id++) {
            String code = feistelGenerator.generate(id);
            assertEquals(7, code.length(), "Generated short code must be 7 characters");
            assertTrue(generatedCodes.add(code), "Duplicate code detected for id: " + id);
        }
    }

    @Test
    void testFeistelGeneratorAvalancheEffect() {
        String code1 = feistelGenerator.generate(1);
        String code2 = feistelGenerator.generate(2);
        String code3 = feistelGenerator.generate(3);

        assertNotEquals(code1, code2);
        assertNotEquals(code2, code3);
        assertNotEquals(code1, code3);
        // Ensure not simply sequential increment
        assertFalse(code2.startsWith(code1.substring(0, 4)));
    }

    @Test
    void testSequentialBase62Generator() {
        assertEquals("0", sequentialGenerator.generate(0));
        assertEquals("1", sequentialGenerator.generate(1));
        assertEquals("a", sequentialGenerator.generate(10));
        assertEquals("10", sequentialGenerator.generate(62));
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

    @Test
    void testRejectLoopbackAndPrivateIpUrls() {
        // Loopback
        assertThrows(InvalidUrlException.class, () ->
                urlService.shortenUrl(new CreateUrlRequest("http://127.0.0.1:8080/test", null), "http://localhost:8080"));
        assertThrows(InvalidUrlException.class, () ->
                urlService.shortenUrl(new CreateUrlRequest("http://localhost:3000", null), "http://localhost:8080"));

        // Cloud Metadata
        assertThrows(InvalidUrlException.class, () ->
                urlService.shortenUrl(new CreateUrlRequest("http://169.254.169.254/latest/meta-data", null), "http://localhost:8080"));

        // RFC 1918 Private subnets
        assertThrows(InvalidUrlException.class, () ->
                urlService.shortenUrl(new CreateUrlRequest("http://10.0.0.1/admin", null), "http://localhost:8080"));
        assertThrows(InvalidUrlException.class, () ->
                urlService.shortenUrl(new CreateUrlRequest("http://192.168.1.1/router", null), "http://localhost:8080"));
    }

    @Test
    void testRejectPastExpirationDate() {
        CreateUrlRequest request = new CreateUrlRequest("https://example.com/future", Instant.now().minus(10, ChronoUnit.MINUTES));
        assertThrows(InvalidUrlException.class, () -> urlService.shortenUrl(request, "http://localhost:8080"));
    }

    @Test
    void testRejectSelfReferencingUrl() {
        CreateUrlRequest request = new CreateUrlRequest("https://myshortener.com/xyz123", null);
        assertThrows(InvalidUrlException.class, () -> urlService.shortenUrl(request, "https://myshortener.com"));
    }

    @Test
    void testShortenUrlConcurrentRaceRecoversGracefully() {
        String longUrl = "https://example.com/concurrent-race";
        when(urlRepository.getNextSequenceId()).thenReturn(200L);

        UrlMapping existingMapping = UrlMapping.builder()
                .id(199L)
                .shortCode("winner1")
                .longUrl(longUrl)
                .createdAt(Instant.now())
                .build();

        // 1st lookup finds nothing
        // save throws DataIntegrityViolationException (another thread inserted in parallel)
        // 2nd lookup finds the newly inserted record
        when(urlRepository.findByLongUrlAndExpiredAtIsNull(longUrl))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(existingMapping));

        when(urlRepository.save(any(UrlMapping.class)))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("uk_urls_active_long_url violation"));

        CreateUrlRequest request = new CreateUrlRequest(longUrl, null);
        CreateUrlResponse response = urlService.shortenUrl(request, "http://localhost:8080");

        assertNotNull(response);
        assertEquals("winner1", response.getShortCode());
        assertEquals("http://localhost:8080/winner1", response.getShortUrl());
    }
}

package com.example.ShortUrl.service;

import com.example.ShortUrl.dto.CreateUrlRequest;
import com.example.ShortUrl.dto.CreateUrlResponse;
import com.example.ShortUrl.entity.UrlMapping;
import com.example.ShortUrl.exception.UrlException.InvalidUrlException;
import com.example.ShortUrl.exception.UrlException.UrlExpiredException;
import com.example.ShortUrl.exception.UrlException.UrlNotFoundException;
import com.example.ShortUrl.generator.ShortCodeGenerator;
import com.example.ShortUrl.repository.UrlRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Instant;

@Service
public class UrlService {

    private final UrlRepository urlRepository;
    private final ShortCodeGenerator shortCodeGenerator;

    @Value("${app.security.block-private-ips:true}")
    private boolean blockPrivateIps = true;

    public UrlService(UrlRepository urlRepository, ShortCodeGenerator shortCodeGenerator) {
        this.urlRepository = urlRepository;
        this.shortCodeGenerator = shortCodeGenerator;
    }

    public void setBlockPrivateIps(boolean blockPrivateIps) {
        this.blockPrivateIps = blockPrivateIps;
    }

    @Transactional
    public CreateUrlResponse shortenUrl(CreateUrlRequest request, String baseUrl) {
        String longUrl = validateAndNormalizeUrl(request.getUrl(), baseUrl);

        // Enforce future expiration if specified
        if (request.getExpiresAt() != null && !request.getExpiresAt().isAfter(Instant.now())) {
            throw new InvalidUrlException("Expiration date must be in the future");
        }

        // Reuse existing active mapping if non-expiring URL already exists
        if (request.getExpiresAt() == null) {
            var existing = urlRepository.findByLongUrlAndExpiredAtIsNull(longUrl);
            if (existing.isPresent()) {
                UrlMapping mapping = existing.get();
                return toResponse(mapping, baseUrl);
            }
        }

        Long id = urlRepository.getNextSequenceId();
        String shortCode = shortCodeGenerator.generate(id);

        UrlMapping mapping = UrlMapping.builder()
                .id(id)
                .shortCode(shortCode)
                .longUrl(longUrl)
                .createdAt(Instant.now())
                .expiredAt(request.getExpiresAt())
                .build();

        try {
            urlRepository.save(mapping);
        } catch (DataIntegrityViolationException ex) {
            // Concurrent submission race condition: another transaction inserted this active URL in parallel
            if (request.getExpiresAt() == null) {
                var existing = urlRepository.findByLongUrlAndExpiredAtIsNull(longUrl);
                if (existing.isPresent()) {
                    return toResponse(existing.get(), baseUrl);
                }
            }
            throw ex;
        }

        return toResponse(mapping, baseUrl);
    }

    @Transactional(readOnly = true)
    public String getOriginalUrl(String shortCode) {
        UrlMapping mapping = urlRepository.findByShortCode(shortCode)
                .orElseThrow(() -> new UrlNotFoundException("Short URL not found for code: " + shortCode));

        if (mapping.getExpiredAt() != null && mapping.getExpiredAt().isBefore(Instant.now())) {
            throw new UrlExpiredException("Short URL has expired");
        }

        return mapping.getLongUrl();
    }

    private String validateAndNormalizeUrl(String rawUrl, String baseUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new InvalidUrlException("URL must not be empty");
        }
        String trimmed = rawUrl.trim();
        try {
            URI uri = URI.create(trimmed);
            String scheme = uri.getScheme();
            if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
                throw new InvalidUrlException("URL must use HTTP or HTTPS protocol");
            }
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                throw new InvalidUrlException("URL must contain a valid host");
            }

            validateHostSecurity(host, baseUrl);

            return trimmed;
        } catch (IllegalArgumentException e) {
            throw new InvalidUrlException("Malformed URL: " + e.getMessage());
        }
    }

    private void validateHostSecurity(String host, String baseUrl) {
        String lowerHost = host.toLowerCase().trim();

        // 1. Prevent self-referencing redirect loops
        if (baseUrl != null && !baseUrl.isBlank()) {
            try {
                URI baseUri = URI.create(baseUrl);
                if (lowerHost.equalsIgnoreCase(baseUri.getHost())) {
                    throw new InvalidUrlException("Cannot shorten URLs pointing to this shortening service");
                }
            } catch (IllegalArgumentException ignored) {}
        }

        if (!blockPrivateIps) {
            return;
        }

        // 2. Reject loopback and local hosts
        if (lowerHost.equals("localhost") || lowerHost.endsWith(".localhost") ||
            lowerHost.equals("127.0.0.1") || lowerHost.equals("::1") || lowerHost.equals("0.0.0.0") ||
            lowerHost.endsWith(".local") || lowerHost.endsWith(".internal")) {
            throw new InvalidUrlException("Access to local or internal hosts is forbidden");
        }

        // 3. Reject Link-Local & Cloud Metadata (169.254.x.x)
        if (lowerHost.startsWith("169.254.")) {
            throw new InvalidUrlException("Access to link-local and cloud metadata addresses is forbidden");
        }

        // 4. Reject RFC 1918 Private IPv4 Addresses
        if (lowerHost.startsWith("10.") || lowerHost.startsWith("192.168.")) {
            throw new InvalidUrlException("Access to private network addresses is forbidden");
        }
        if (lowerHost.matches("^172\\.(1[6-9]|2[0-9]|3[0-1])\\..*")) {
            throw new InvalidUrlException("Access to private network addresses is forbidden");
        }

        // 5. DNS-level validation if hostname resolves to private/loopback IP
        try {
            InetAddress[] addresses = InetAddress.getAllByName(lowerHost);
            for (InetAddress addr : addresses) {
                if (addr.isLoopbackAddress() || addr.isSiteLocalAddress() || addr.isLinkLocalAddress() || addr.isAnyLocalAddress()) {
                    throw new InvalidUrlException("Target host resolves to a forbidden private or loopback IP address");
                }
            }
        } catch (UnknownHostException ignored) {
            // DNS resolution skipped if offline/unresolved; host pattern was already validated
        }
    }

    private CreateUrlResponse toResponse(UrlMapping mapping, String baseUrl) {
        String shortUrl = baseUrl.replaceAll("/+$", "") + "/" + mapping.getShortCode();
        return new CreateUrlResponse(
                mapping.getShortCode(),
                shortUrl,
                mapping.getLongUrl(),
                mapping.getExpiredAt()
        );
    }
}

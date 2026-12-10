package com.liveops.service;

import com.liveops.config.AppProperties;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;

@Component
public class UrlSecurityValidator {

    private final AppProperties properties;

    public UrlSecurityValidator(AppProperties properties) {
        this.properties = properties;
    }

    public void validateOutboundUrl(String rawUrl) {
        URI uri;
        try {
            uri = URI.create(rawUrl);
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("Invalid URL format");
        }
        String scheme = uri.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
            throw new BadRequestException("URL must use http or https");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new BadRequestException("URL must contain a valid host");
        }
        if (!properties.allowPrivateHealthUrls()) {
            try {
                InetAddress addr = InetAddress.getByName(uri.getHost());
                if (addr.isAnyLocalAddress()
                        || addr.isLoopbackAddress()
                        || addr.isLinkLocalAddress()
                        || addr.isSiteLocalAddress()) {
                    throw new BadRequestException("Private or loopback URLs are disabled");
                }
            } catch (BadRequestException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new BadRequestException("Unable to resolve host");
            }
        }
    }
}

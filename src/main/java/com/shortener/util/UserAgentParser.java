package com.shortener.util;

import org.springframework.stereotype.Component;
import ua_parser.Client;
import ua_parser.Parser;

/**
 * Thin wrapper around ua-parser so the rest of the codebase depends on a
 * simple record instead of the third-party Client type directly - keeps the
 * dependency swappable and the service layer easy to unit test.
 */
@Component
public class UserAgentParser {

    private final Parser parser = new Parser();

    public ParsedAgent parse(String userAgentHeader) {
        if (userAgentHeader == null || userAgentHeader.isBlank()) {
            return new ParsedAgent("Unknown", "Unknown", "Unknown");
        }
        try {
            Client client = parser.parse(userAgentHeader);
            String browser = client.userAgent != null && client.userAgent.family != null
                    ? client.userAgent.family : "Unknown";
            String os = client.os != null && client.os.family != null
                    ? client.os.family : "Unknown";
            String device = client.device != null && client.device.family != null
                    ? client.device.family : "Unknown";
            return new ParsedAgent(browser, os, device);
        } catch (Exception e) {
            // Never let a malformed UA header break the redirect path.
            return new ParsedAgent("Unknown", "Unknown", "Unknown");
        }
    }

    public record ParsedAgent(String browser, String os, String device) {
    }
}

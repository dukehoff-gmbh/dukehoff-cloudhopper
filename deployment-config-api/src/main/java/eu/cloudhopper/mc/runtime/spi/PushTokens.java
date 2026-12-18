package eu.cloudhopper.mc.runtime.spi;

/*-
 * #%L
 * deployment-config-api - a library from the "Cloudhopper" project.
 * 
 * Dukehoff GmbH designates this particular file as subject to the "Classpath"
 * exception as provided in the LICENSE-EXCEPTIONS file that accompanies this code.
 * %%
 * Copyright (C) 2024 - 2026 Dukehoff GmbH
 * %%
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public
 * License along with this program.  If not, see
 * <http://www.gnu.org/licenses/gpl-3.0.html>.
 * #L%
 */

import eu.cloudhopper.mc.runtime.PushChannel;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The tokens in the URLs of {@link eu.cloudhopper.mc.runtime.PushTicket}s, for the push
 * implementations of the targets: whoever issues a ticket (a function) and whoever accepts the
 * connection (the runtime or a gateway service) share a key.
 *
 * <p>A token names the channel, the subject, the topics and when it expires, and is signed with
 * HMAC-SHA256: {@code v1.<channel>.<subject>.<expiresAt>.<topics>.<signature>}, with channel,
 * subject, topics (joined with {@code ,}) and signature in Base64url. It contains no secret, but
 * whoever has it can connect until it expires.</p>
 */
public final class PushTokens {

    /** How long a ticket can be used to connect. */
    public static final Duration TICKET_LIFETIME = Duration.ofMinutes(2);

    /** The fewest bytes a key has. */
    public static final int MIN_KEY_BYTES = 32;

    private static final String VERSION = "v1";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private PushTokens() {
    }

    /**
     * What a valid token grants.
     *
     * @param channel   the channel
     * @param subject   who connects
     * @param topics    the topics of the connection
     * @param expiresAt when the token expires, in seconds since the epoch
     */
    public record Grant(String channel, String subject, List<String> topics, long expiresAt) {
    }

    /**
     * Issues a token.
     *
     * @param key       the shared key, at least {@value #MIN_KEY_BYTES} bytes
     * @param channel   the channel
     * @param subject   who connects; may be {@code null}
     * @param topics    the topics, at least one, each valid for {@link PushChannel#checkTopic}
     * @param expiresAt when the token expires, in seconds since the epoch
     * @return the token
     * @throws IllegalArgumentException if no topic is given or a topic name is not valid
     */
    public static String issue(byte[] key, String channel, String subject, Collection<String> topics,
            long expiresAt) {
        if (topics == null || topics.isEmpty()) {
            throw new IllegalArgumentException("A push ticket needs at least one topic");
        }
        topics.forEach(PushChannel::checkTopic);
        String unsigned = VERSION + "." + encode(channel) + "." + encode(subject == null ? "" : subject) + "."
                + expiresAt + "." + encode(String.join(",", topics));
        return unsigned + "." + ENCODER.encodeToString(sign(key, unsigned));
    }

    /**
     * Checks a token for a channel.
     *
     * @param key     the shared key
     * @param token   the token
     * @param channel the channel the connection is for
     * @param now     the current time
     * @return what the token grants
     * @throws IllegalArgumentException if the token is malformed, not signed with the key, for
     *                                  another channel or expired; the message does not repeat
     *                                  the token
     */
    public static Grant verify(byte[] key, String token, String channel, Instant now) {
        String[] parts = token == null ? new String[0] : token.split("\\.", -1);
        if (parts.length != 6 || !VERSION.equals(parts[0])) {
            throw new IllegalArgumentException("not a push token");
        }
        String unsigned = token.substring(0, token.lastIndexOf('.'));
        // compare the encoded form: the last Base64 character has unused bits that a decoder
        // ignores, so comparing decoded bytes would accept more than one spelling of a token
        byte[] expected = ENCODER.encodeToString(sign(key, unsigned)).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected, parts[5].getBytes(StandardCharsets.US_ASCII))) {
            throw new IllegalArgumentException("invalid signature");
        }
        String tokenChannel = decode(parts[1]);
        if (!tokenChannel.equals(channel)) {
            throw new IllegalArgumentException("token for channel " + tokenChannel + ", not " + channel);
        }
        long expiresAt;
        try {
            expiresAt = Long.parseLong(parts[3]);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("not a push token");
        }
        if (now.getEpochSecond() >= expiresAt) {
            throw new IllegalArgumentException("token expired");
        }
        String subject = decode(parts[2]);
        List<String> topics = Arrays.asList(decode(parts[4]).split(","));
        return new Grant(tokenChannel, subject.isEmpty() ? null : subject, List.copyOf(topics), expiresAt);
    }

    /**
     * Issues the token of a message that a function hands to a gateway service. It is signed with
     * a key derived from the shared key, so a ticket of a browser cannot send, and it names the
     * SHA-256 hash of the message, so it is valid only for that message.
     *
     * @param key       the shared key
     * @param channel   the channel
     * @param topic     the topic of the message
     * @param message   the message as it is sent
     * @param expiresAt when the token expires, in seconds since the epoch
     * @return the token
     */
    public static String issueMessage(byte[] key, String channel, String topic, byte[] message, long expiresAt) {
        return issue(messageKey(key), channel, hash(message), List.of(topic), expiresAt);
    }

    /**
     * Checks the token of a message, see {@link #issueMessage}.
     *
     * @param key     the shared key
     * @param token   the token
     * @param channel the channel the message is for
     * @param message the message as it was received
     * @param now     the current time
     * @return the topic of the message
     * @throws IllegalArgumentException if the token is not valid for this channel and message
     */
    public static String verifyMessage(byte[] key, String token, String channel, byte[] message, Instant now) {
        Grant grant = verify(messageKey(key), token, channel, now);
        if (grant.topics().size() != 1 || !hash(message).equals(grant.subject())) {
            throw new IllegalArgumentException("token for another message");
        }
        return grant.topics().get(0);
    }

    private static byte[] messageKey(byte[] key) {
        return sign(key, "cloudhopper-push-message");
    }

    private static String hash(byte[] message) {
        try {
            return ENCODER.encodeToString(MessageDigest.getInstance("SHA-256").digest(message));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /**
     * Reads a key from its configuration value.
     *
     * @param base64 the key in Base64 or Base64url
     * @return the key
     * @throws IllegalArgumentException if it is not Base64 or shorter than {@value #MIN_KEY_BYTES} bytes
     */
    public static byte[] key(String base64) {
        byte[] key;
        try {
            key = Base64.getMimeDecoder().decode(base64.trim().replace('-', '+').replace('_', '/'));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("The push key is not Base64", e);
        }
        if (key.length < MIN_KEY_BYTES) {
            throw new IllegalArgumentException("The push key has " + key.length + " bytes; it needs at least "
                    + MIN_KEY_BYTES);
        }
        return key;
    }

    private static String encode(String text) {
        return ENCODER.encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String part) {
        try {
            return new String(DECODER.decode(part), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("not a push token");
        }
    }

    private static byte[] sign(byte[] key, String text) {
        if (key == null || key.length < MIN_KEY_BYTES) {
            throw new IllegalArgumentException("The push key needs at least " + MIN_KEY_BYTES + " bytes");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available", e);
        }
    }
}

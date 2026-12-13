package dev.credroster.audit.stream;

import dev.credroster.audit.AuditRecord;
import dev.credroster.audit.AuditSeverity;
import dev.credroster.source.OutboundUrlGuard;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import javax.net.ssl.SSLSocket;
import java.io.IOException;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Sends a batch as RFC 5424 syslog messages, the MSG part being the record's JSON. Over TCP and TLS (RFC 5425) the frames
 * are octet-counted; over UDP (RFC 5426) each message is one datagram, and may be lost without notice.
 *
 * <p>PRI is facility {@code auth} (4) times 8 plus the record's severity; APP-NAME is {@code credroster}; MSGID is the
 * action; there is no structured data (the JSON carries everything, so no enterprise number is needed).
 */
@Singleton
class SyslogStreamSender implements StreamSender {

    static final int FACILITY_AUTH = 4;
    static final int TIMEOUT_MILLIS = 10_000;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ISO_INSTANT;

    private final OutboundUrlGuard guard;

    SyslogStreamSender(OutboundUrlGuard guard) {
        this.guard = guard;
    }

    @Override
    public void send(StreamSettings settings, @Nullable String headerValue, List<AuditRecord> records,
                     List<String> lines) throws StreamException {
        try {
            guard.checkHost(settings.host());
        } catch (IllegalArgumentException e) {
            throw new StreamException("Host: " + e.getMessage());
        }
        StreamSettings.Transport transport = StreamSettings.Transport.valueOf(settings.transport());
        String hostname = hostname();
        try {
            if (transport == StreamSettings.Transport.UDP) {
                try (DatagramSocket socket = new DatagramSocket()) {
                    InetAddress address = InetAddress.getByName(settings.host());
                    for (int i = 0; i < records.size(); i++) {
                        byte[] message = message(records.get(i), lines.get(i), hostname);
                        socket.send(new DatagramPacket(message, message.length, address, settings.port()));
                    }
                }
                return;
            }
            try (Socket socket = transport == StreamSettings.Transport.TLS
                    ? tls(settings) : new Socket()) {
                if (transport == StreamSettings.Transport.TCP) {
                    socket.connect(new InetSocketAddress(settings.host(), settings.port()), TIMEOUT_MILLIS);
                }
                socket.setSoTimeout(TIMEOUT_MILLIS);
                OutputStream out = socket.getOutputStream();
                for (int i = 0; i < records.size(); i++) {
                    byte[] message = message(records.get(i), lines.get(i), hostname);
                    out.write((message.length + " ").getBytes(StandardCharsets.US_ASCII));
                    out.write(message);
                }
                out.flush();
            }
        } catch (IOException e) {
            throw new StreamException("could not deliver to " + settings.host() + ":" + settings.port() + ": "
                    + e.getMessage(), e);
        }
    }

    private static Socket tls(StreamSettings settings) throws IOException {
        SSLSocket socket = (SSLSocket) Tls.context(settings.caPem()).getSocketFactory().createSocket();
        socket.connect(new InetSocketAddress(settings.host(), settings.port()), TIMEOUT_MILLIS);
        var params = socket.getSSLParameters();
        params.setEndpointIdentificationAlgorithm("HTTPS");
        socket.setSSLParameters(params);
        socket.startHandshake();
        return socket;
    }

    /** One RFC 5424 message: {@code <PRI>1 TIMESTAMP HOSTNAME credroster - ACTION - JSON}. */
    static byte[] message(AuditRecord record, String json, String hostname) {
        int severity = AuditSeverity.valueOf(record.severity().toUpperCase(Locale.ROOT)).syslogCode();
        String msgid = record.action().length() > 32 ? record.action().substring(0, 32) : record.action();
        String header = "<" + (FACILITY_AUTH * 8 + severity) + ">1 " + TIME.format(record.time()) + " " + hostname
                + " credroster - " + msgid + " - ";
        return (header + json).getBytes(StandardCharsets.UTF_8);
    }

    private static String hostname() {
        try {
            String name = InetAddress.getLocalHost().getHostName();
            return name == null || name.isBlank() ? "-" : name.replaceAll("[^\\x21-\\x7e]", "");
        } catch (IOException e) {
            return "-";
        }
    }
}

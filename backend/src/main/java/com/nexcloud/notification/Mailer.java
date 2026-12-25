package com.nexcloud.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexcloud.common.AppProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** Sends after commit and off the request thread, so response time does not reveal whether an account exists. */
@Component
public class Mailer {
    public record Mail(String to, String subject, String body) { }

    private static final Logger log = LoggerFactory.getLogger(Mailer.class);
    private static final URI RESEND_ENDPOINT = URI.create("https://api.resend.com/emails");

    private final JavaMailSender sender;
    private final AppProperties props;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public Mailer(JavaMailSender sender, AppProperties props, ObjectMapper mapper) {
        this.sender = sender;
        this.props = props;
        this.mapper = mapper;
    }

    @Async
    @TransactionalEventListener
    public void send(Mail mail) {
        if (props.resendApiKey() != null && !props.resendApiKey().isBlank()) {
            sendViaResend(mail);
        } else {
            sendViaSmtp(mail);
        }
    }

    private void sendViaResend(Mail mail) {
        try {
            String payload = mapper.writeValueAsString(Map.of(
                    "from", props.mailFrom(),
                    "to", List.of(mail.to()),
                    "subject", mail.subject(),
                    "text", mail.body()));
            HttpRequest req = HttpRequest.newBuilder(RESEND_ENDPOINT)
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + props.resendApiKey().trim())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() >= 400) {
                // Body and recipient are not logged: the body carries a one-time token.
                log.error("Resend API returned HTTP {}", res.statusCode());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("Could not send mail via Resend: interrupted");
        } catch (Exception e) {
            log.error("Could not send mail via Resend: {}", e.getClass().getSimpleName());
        }
    }

    private void sendViaSmtp(Mail mail) {
        try {
            SimpleMailMessage m = new SimpleMailMessage();
            m.setFrom(props.mailFrom());
            m.setTo(mail.to());
            m.setSubject(mail.subject());
            m.setText(mail.body());
            sender.send(m);
        } catch (RuntimeException e) {
            // Body and recipient are not logged: the body carries a one-time token.
            log.error("Could not send mail: {}", e.getClass().getSimpleName());
        }
    }
}

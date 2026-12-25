package com.nexcloud.notification;

import com.nexcloud.common.AppProperties;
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
    private final JavaMailSender sender;
    private final AppProperties props;

    public Mailer(JavaMailSender sender, AppProperties props) {
        this.sender = sender;
        this.props = props;
    }

    @Async
    @TransactionalEventListener
    public void send(Mail mail) {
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

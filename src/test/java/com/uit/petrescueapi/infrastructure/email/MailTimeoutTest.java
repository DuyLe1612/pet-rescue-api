package com.uit.petrescueapi.infrastructure.email;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.time.Duration;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Render's free plan drops SMTP traffic, so a send waits for the network forever unless JavaMail has
 * timeouts. A stuck send holds an @Async thread, the same pool the AI workers use.
 */
class MailTimeoutTest {

    @Test
    void aSendToAnUnreachableServerGivesUpWithinSeconds() throws Exception {
        Properties app = PropertiesLoaderUtils.loadProperties(new FileSystemResource("src/main/resources/application.properties"));
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost("10.255.255.1"); // not routable: packets are dropped, like Render's blocked ports
        sender.setPort(587);
        Properties mail = new Properties();
        app.stringPropertyNames().stream()
                .filter(key -> key.startsWith("spring.mail.properties."))
                .forEach(key -> mail.put(key.substring("spring.mail.properties.".length()), app.getProperty(key)));
        mail.remove("mail.smtp.auth");
        sender.setJavaMailProperties(mail);
        SimpleMailMessage message = new SimpleMailMessage();
        message.setTo("someone@example.test");
        message.setFrom("noreply@example.test");
        message.setText("hi");

        long start = System.nanoTime();
        assertThatThrownBy(() -> sender.send(message)).isInstanceOf(MailException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));
    }

    @Test
    void theHealthCheckDoesNotWaitForTheMailServer() throws Exception {
        Properties app = PropertiesLoaderUtils.loadProperties(new FileSystemResource("src/main/resources/application.properties"));

        assertThat(app.getProperty("management.health.mail.enabled")).isEqualTo("false");
    }
}

package com.fitpulse.service;

import com.fitpulse.model.dto.SupportForm;
import com.fitpulse.model.entity.SupportMessage;
import com.fitpulse.model.enums.SupportCategory;
import com.fitpulse.repository.SupportMessageRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Email to the support address when someone writes to support. */
class SupportNotifierTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<JavaMailSender> provider(JavaMailSender sender) {
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        when(provider.getObject()).thenReturn(sender);
        return provider;
    }

    private static SupportMessage message() {
        var message = new SupportMessage(SupportCategory.PROBLEM, "Не се зарежда\r\nBcc: someone@example.com",
                "Програмата не се отваря.", "ivan@example.com", null);
        ReflectionTestUtils.setField(message, "id", 42L);
        return message;
    }

    @Test void emailsTheSupportAddressWithReplyToTheSender() {
        var sender = mock(JavaMailSender.class);
        var notifier = new SupportNotifier(provider(sender), "fitpulse.support.bg@gmail.com", "", "https://fitpulse.example/", true);
        assertThat(notifier.active()).isTrue();

        notifier.newMessage(message());

        var sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender, timeout(5000)).send(sent.capture());
        SimpleMailMessage email = sent.getValue();
        assertThat(email.getTo()).containsExactly("fitpulse.support.bg@gmail.com");
        assertThat(email.getFrom()).isEqualTo("fitpulse.support.bg@gmail.com");
        assertThat(email.getReplyTo()).isEqualTo("ivan@example.com");
        // A line break in the subject cannot add mail headers.
        assertThat(email.getSubject()).isEqualTo("[FitPulse] Ново съобщение: Не се зарежда Bcc: someone@example.com").doesNotContain("\n", "\r");
        assertThat(email.getText()).contains("Категория: Докладвай проблем", "Програмата не се отваря.",
                "https://fitpulse.example/admin/messages/42");
    }

    @Test void withoutSmtpOrWhenSwitchedOffNothingIsSent() {
        var off = new SupportNotifier(provider(null), "fitpulse.support.bg@gmail.com", "", "http://localhost:8080", true);
        assertThat(off.active()).isFalse();
        off.newMessage(message());

        var sender = mock(JavaMailSender.class);
        var disabled = new SupportNotifier(provider(sender), "fitpulse.support.bg@gmail.com", "", "http://localhost:8080", false);
        assertThat(disabled.active()).isFalse();
        disabled.newMessage(message());
        verifyNoInteractions(sender);
    }

    @Test void submittingASupportMessageNotifiesAfterSaving() throws Exception {
        var repository = mock(SupportMessageRepository.class);
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        var notifier = mock(SupportNotifier.class);
        var form = new SupportForm();
        form.setCategory(SupportCategory.QUESTION);
        form.setSubject("Въпрос");
        form.setDescription("Как се сменя режимът?");
        form.setReplyEmail("ivan@example.com");

        new SupportService(repository, mock(SupportImageStorage.class), notifier).submit(form, null);

        verify(notifier).newMessage(argThat(saved -> saved.getSubject().equals("Въпрос")));
    }
}

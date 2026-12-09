package com.bank.management.notification.inbox;

import java.util.Map;
import org.springframework.stereotype.Component;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * Turns a type, a language and some values into a title and a message (DESIGN §10).
 *
 * <p><b>Why templates, not text in Java:</b> the words live in files, one per type and language,
 * and can be changed without touching code. Thymeleaf's TEXT mode: {@code [(${amount})]} prints a
 * value, {@code [# th:if="..."]…[/]} keeps a part only if a condition holds.
 *
 * <p><b>File format:</b> {@code notification-templates/en/TRANSFER_SENT.txt}. The first line is the
 * title, the other lines are the message. The message's line breaks and extra spaces are joined into
 * single spaces, so a template can be split over lines to stay readable.
 */
@Component
public class NotificationTemplates {
    private static final String NEW_LINE = "\n";

    private final TemplateEngine templateEngine;

    public NotificationTemplates() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("notification-templates/");
        resolver.setSuffix(".txt");
        resolver.setTemplateMode(TemplateMode.TEXT);
        resolver.setCharacterEncoding("UTF-8");
        // A missing file fails loudly instead of rendering an empty notification.
        resolver.setCheckExistence(true);
        // Read each file once; they never change while the service runs.
        resolver.setCacheable(true);
        this.templateEngine = new TemplateEngine();
        this.templateEngine.setTemplateResolver(resolver);
    }

    public RenderedText render(NotificationType type, NotificationLanguage language, Map<String, ?> values) {
        String name = language.name().toLowerCase() + "/" + type.name();
        Context context = new Context(language.locale());
        values.forEach(context::setVariable);
        String text = templateEngine.process(name, context).replace("\r\n", NEW_LINE).strip();

        int endOfTitle = text.indexOf(NEW_LINE);
        if (endOfTitle < 0) {
            throw new IllegalStateException("Template " + name + " has no message line");
        }
        String title = text.substring(0, endOfTitle).strip();
        // Plain spaces and line breaks only: \s would also eat the narrow no-break space inside
        // French amounts (1 234,50).
        String message = text.substring(endOfTitle + 1).replaceAll("[ \t\n]+", " ").strip();
        if (title.isEmpty() || message.isEmpty()) {
            throw new IllegalStateException("Template " + name + " gave an empty title or message");
        }
        return new RenderedText(title, message);
    }
}

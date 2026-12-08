package dev.nquangit.corestra.ui.component;

import org.junit.jupiter.api.Test;

import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AwsSigV4FormTest {
    @Test
    void contentSha256FollowsTheServiceUntilTheUserChoosesItself() throws Exception {
        AwsSigV4Form form = onEdt(() -> new AwsSigV4Form(""));
        JTextField service = onEdt(() -> named(form, "awsService", JTextField.class));
        JCheckBox box = onEdt(() -> named(form, "awsContentSha256", JCheckBox.class));

        onEdt(() -> { service.setText("s3"); return null; });
        assertTrue(onEdt(box::isSelected));
        assertTrue(onEdt(form::configText).contains("contentSha256=true"));
        onEdt(() -> { service.setText("execute-api"); return null; });
        assertFalse(onEdt(box::isSelected));

        onEdt(() -> { box.doClick(); return null; });       // the user's explicit choice wins from now on
        onEdt(() -> { service.setText("s3"); return null; });
        onEdt(() -> { box.doClick(); return null; });
        onEdt(() -> { service.setText("lambda"); return null; });
        assertFalse(onEdt(box::isSelected));

        AwsSigV4Form saved = onEdt(() -> new AwsSigV4Form("service=lambda\ncontentSha256=true"));
        onEdt(() -> { named(saved, "awsService", JTextField.class).setText("s3x"); return null; });
        assertTrue(onEdt(() -> named(saved, "awsContentSha256", JCheckBox.class).isSelected()), "a saved choice is kept");
    }

    @Test
    void loadsTemplatesAndEqualsSignsAndWritesTheCanonicalOrder() throws Exception {
        AwsSigV4Form form = onEdt(() -> new AwsSigV4Form("""
                # credentials stay as templates
                service = execute-api
                secretKey={{credentials.awsSecretKey}}=suffix
                accessKey = {{credentials.awsAccessKey}}
                sessionToken={{session.awsToken}}
                region={{auth.awsRegion}}
                signedHeaders=host;x-custom
                payload=unsigned
                contentSha256=false
                """));

        assertEquals("""
                accessKey={{credentials.awsAccessKey}}
                secretKey={{credentials.awsSecretKey}}=suffix
                sessionToken={{session.awsToken}}
                region={{auth.awsRegion}}
                service=execute-api
                signedHeaders=host;x-custom
                payload=unsigned
                contentSha256=false""", onEdt(form::configText));
    }

    @Test
    void appliesDefaultsWithoutTreatingEveryServiceAsS3() throws Exception {
        AwsSigV4Form defaults = onEdt(() -> new AwsSigV4Form(""));
        assertEquals("all", onEdt(() -> named(defaults, "awsSignedHeaders", JTextField.class).getText()));
        assertEquals("signed", onEdt(() -> named(defaults, "awsPayload", JComboBox.class).getSelectedItem()));
        assertFalse(onEdt(() -> named(defaults, "awsContentSha256", JCheckBox.class).isSelected()));

        AwsSigV4Form s3 = onEdt(() -> new AwsSigV4Form("service=s3"));
        assertTrue(onEdt(() -> named(s3, "awsContentSha256", JCheckBox.class).isSelected()));

        AwsSigV4Form explicit = onEdt(() -> new AwsSigV4Form("service=s3\ncontentSha256=false"));
        assertFalse(onEdt(() -> named(explicit, "awsContentSha256", JCheckBox.class).isSelected()));
    }

    @Test
    void reportsEachBlankRequiredField() throws Exception {
        for (String config : new String[]{
                "secretKey=secret\nregion=us-east-1\nservice=s3",
                "accessKey=access\nregion=us-east-1\nservice=s3",
                "accessKey=access\nsecretKey=secret\nservice=s3",
                "accessKey=access\nsecretKey=secret\nregion=us-east-1"
        }) {
            assertTrue(onEdt(() -> new AwsSigV4Form(config).validationError()) != null);
        }
        assertNull(onEdt(() -> new AwsSigV4Form(
                "accessKey=access\nsecretKey=secret\nregion=us-east-1\nservice=s3").validationError()));
    }

    @Test
    void omitsBlankSessionToken() throws Exception {
        AwsSigV4Form form = onEdt(() -> new AwsSigV4Form(
                "accessKey=access\nsecretKey=secret\nsessionToken=   \nregion=us-east-1\nservice=s3"));

        assertFalse(onEdt(form::configText).contains("sessionToken="));
    }

    private static <T extends Component> T named(Container parent, String name, Class<T> type) {
        T found = find(parent, name, type);
        if (found == null) throw new AssertionError("Component not found: " + name);
        return found;
    }

    private static <T extends Component> T find(Container parent, String name, Class<T> type) {
        for (Component component : parent.getComponents()) {
            if (name.equals(component.getName()) && type.isInstance(component)) return type.cast(component);
            if (component instanceof Container child) {
                T found = find(child, name, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static <T> T onEdt(ThrowingSupplier<T> supplier) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                result.set(supplier.get());
            } catch (Throwable throwable) {
                failure.set(throwable);
            }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
        return result.get();
    }

    @FunctionalInterface
    private interface ThrowingSupplier<T> {
        T get() throws Exception;
    }
}

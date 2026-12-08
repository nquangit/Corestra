package dev.nquangit.corestra.ui.component;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import java.awt.Component;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Compact editor for the plain-text configuration stored by an AWS SigV4 injection rule. */
public final class AwsSigV4Form extends JPanel {
    private static final String TITLE = "AWS SigV4 signing";

    private final JTextField accessKey = field("awsAccessKey", 20);
    private final JTextField secretKey = field("awsSecretKey", 20);
    private final JTextField sessionToken = field("awsSessionToken", 44);
    private final JTextField region = field("awsRegion", 14);
    private final JTextField service = field("awsService", 14);
    private final JTextField signedHeaders = field("awsSignedHeaders", 20);
    private final JComboBox<String> payload = new JComboBox<>(new String[]{"signed", "unsigned"});
    private final JCheckBox contentSha256 = new JCheckBox("Send X-Amz-Content-Sha256");

    /** Creates a form populated from a {@code key=value} block. */
    public AwsSigV4Form(String configText) {
        super(new GridBagLayout());
        setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        payload.setName("awsPayload");
        contentSha256.setName("awsContentSha256");

        Map<String, String> values = parse(configText);
        accessKey.setText(values.getOrDefault("accessKey", ""));
        secretKey.setText(values.getOrDefault("secretKey", ""));
        sessionToken.setText(values.getOrDefault("sessionToken", ""));
        region.setText(values.getOrDefault("region", ""));
        service.setText(values.getOrDefault("service", ""));
        signedHeaders.setText(values.getOrDefault("signedHeaders", "all"));
        payload.setSelectedItem("unsigned".equals(values.get("payload")) ? "unsigned" : "signed");
        contentSha256.setSelected(values.containsKey("contentSha256")
                ? Boolean.parseBoolean(values.get("contentSha256"))
                : "s3".equalsIgnoreCase(service.getText()));
        // Until the user clicks the box (or the config set it), it follows the s3 default of the Service field.
        boolean[] chosen = {values.containsKey("contentSha256")};
        contentSha256.addActionListener(event -> chosen[0] = true);
        service.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void follow() {
                if (!chosen[0]) contentSha256.setSelected("s3".equalsIgnoreCase(service.getText().strip()));
            }
            @Override public void insertUpdate(javax.swing.event.DocumentEvent event) { follow(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent event) { follow(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent event) { follow(); }
        });

        addField("Access key:", accessKey, 0, 0, 1);
        addField("Secret key:", secretKey, 0, 2, 1);
        addField("Session token:", sessionToken, 1, 0, 4);
        addField("Region:", region, 2, 0, 1);
        addField("Service:", service, 2, 2, 1);
        addField("Signed headers:", signedHeaders, 3, 0, 1);
        addField("Payload:", payload, 3, 2, 1);

        GridBagConstraints checkboxConstraints = constraints(4, 3);
        checkboxConstraints.weightx = 0;
        checkboxConstraints.fill = GridBagConstraints.NONE;
        add(contentSha256, checkboxConstraints);

        WrappedText hint = new WrappedText(
                "Values accept {{credentials.*}}, {{auth.*}} and {{session.*}} placeholders.\n"
                        + "\"all\" signs every header except Authorization, User-Agent, Expect, Content-Length, "
                        + "Connection and X-Amzn-Trace-Id. Signing runs after every other inject rule. "
                        + "For S3, use an unsigned payload and enable X-Amz-Content-Sha256.", 760);
        GridBagConstraints hintConstraints = constraints(0, 4);
        hintConstraints.gridwidth = 5;
        hintConstraints.weightx = 1;
        hintConstraints.fill = GridBagConstraints.HORIZONTAL;
        hintConstraints.insets = new Insets(8, 2, 0, 2);
        add(hint, hintConstraints);
    }

    /** Returns the canonical configuration block, without a trailing newline. */
    public String configText() {
        List<String> lines = new ArrayList<>();
        lines.add("accessKey=" + accessKey.getText().strip());
        lines.add("secretKey=" + secretKey.getText().strip());
        if (!sessionToken.getText().isBlank()) lines.add("sessionToken=" + sessionToken.getText().strip());
        lines.add("region=" + region.getText().strip());
        lines.add("service=" + service.getText().strip());
        lines.add("signedHeaders=" + (signedHeaders.getText().isBlank() ? "all" : signedHeaders.getText().strip()));
        lines.add("payload=" + payload.getSelectedItem());
        lines.add("contentSha256=" + contentSha256.isSelected());
        return String.join("\n", lines);
    }

    /** Returns a short validation message, or {@code null} when all required fields are present. */
    public String validationError() {
        if (accessKey.getText().isBlank()) return "Access key is required.";
        if (secretKey.getText().isBlank()) return "Secret key is required.";
        if (region.getText().isBlank()) return "Region is required.";
        if (service.getText().isBlank()) return "Service is required.";
        return null;
    }

    /** Opens a validated form and returns the edited block, or an empty result when cancelled. */
    public static Optional<String> edit(Component parent, String configText) {
        AwsSigV4Form form = new AwsSigV4Form(configText);
        while (FormDialogs.showForm(parent, form, TITLE)) {
            String error = form.validationError();
            if (error == null) return Optional.of(form.configText());
            JOptionPane.showMessageDialog(parent, error, TITLE, JOptionPane.ERROR_MESSAGE);
        }
        return Optional.empty();
    }

    /** Returns a secret-safe summary for table cells. */
    public static String displaySummary(String configText) {
        Map<String, String> values = parse(configText);
        String region = values.getOrDefault("region", "");
        String service = values.getOrDefault("service", "");
        return region.isBlank() && service.isBlank() ? "AWS SigV4" : "AWS SigV4 " + region + "/" + service;
    }

    private void addField(String text, Component field, int row, int column, int fieldWidth) {
        JLabel label = new JLabel(text);
        label.setLabelFor(field);
        GridBagConstraints labelConstraints = constraints(column, row);
        labelConstraints.fill = GridBagConstraints.NONE;
        labelConstraints.weightx = 0;
        add(label, labelConstraints);

        GridBagConstraints fieldConstraints = constraints(column + 1, row);
        fieldConstraints.gridwidth = fieldWidth;
        fieldConstraints.weightx = 1;
        fieldConstraints.fill = GridBagConstraints.HORIZONTAL;
        add(field, fieldConstraints);
    }

    private static GridBagConstraints constraints(int x, int y) {
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridx = x;
        constraints.gridy = y;
        constraints.anchor = GridBagConstraints.WEST;
        constraints.insets = new Insets(3, x == 0 ? 2 : 6, 3, 2);
        return constraints;
    }

    private static JTextField field(String name, int columns) {
        JTextField field = new JTextField(columns);
        field.setName(name);
        return field;
    }

    private static Map<String, String> parse(String configText) {
        Map<String, String> values = new HashMap<>();
        if (configText == null || configText.isBlank()) return values;
        for (String rawLine : configText.lines().toList()) {
            String line = rawLine.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int separator = line.indexOf('=');
            if (separator < 0) continue;
            values.put(line.substring(0, separator).strip(), line.substring(separator + 1).strip());
        }
        return values;
    }
}

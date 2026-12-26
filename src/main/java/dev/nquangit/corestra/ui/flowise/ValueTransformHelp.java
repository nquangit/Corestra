package dev.nquangit.corestra.ui.flowise;

import dev.nquangit.corestra.ui.component.StyledButton;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.http.transform.TransformGroup;
import dev.nquangit.corestra.http.transform.TransformGroups;
import dev.nquangit.corestra.http.transform.ValueTransformResult;
import dev.nquangit.corestra.http.transform.ValueTransformService;
import dev.nquangit.corestra.ui.component.Toast;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.HexFormat;
import java.util.List;

/** Shared syntax reference and sample-value tester for extract/inject transform chains. */
final class ValueTransformHelp {
    private static final String SYNTAX = """
            One transform per line; operations run from top to bottom.
            Names are case-insensitive. Arguments are literal, without quotes.

            trim                              Remove surrounding whitespace
            lowercase (or lower)              Convert to lowercase
            uppercase (or upper)              Convert to uppercase
            urlEncode / urlDecode             UTF-8 form encoding (+ means space)
            base64Encode                      Raw bytes → Base64; text uses UTF-8
            base64Decode                      Base64 → UTF-8 text
            base64UrlEncode / base64UrlDecode URL-safe Base64 without padding / decode to UTF-8
            hexEncode                         Raw bytes or UTF-8 text → hex
            decodeText[:CHARSET]               Raw bytes → text; default UTF-8, strict
            substring:START[:END]             Slice bytes/text; 0-based, END exclusive
            prefix:TEXT / suffix:TEXT          Add literal text before / after value
            stripPrefix:TEXT / stripSuffix:TEXT Remove only if present (case-sensitive)
            replaceRegex:PATTERN=>REPLACEMENT  Java regex, all matches; $1 = group 1
            urlOrigin / urlHost / urlPort / urlPath Parts of an absolute http(s) URL; path keeps ?query
            totp[:DIGITS[:PERIOD[:ALGORITHM]]] Base32 or otpauth:// secret → current code
                                              Inject rules only (an extracted code expires);
                                              e.g. totp, totp:8, totp::60, totp:6:30:SHA256
            md5 / sha1 / sha256 / sha512 / crc32 Checksum of bytes or UTF-8 text → lowercase hex
            hmac:ALG:KEY                      HMAC → lowercase hex; ALG md5/sha1/sha256/sha384/sha512
            hmacBase64:ALG:KEY                HMAC → standard padded Base64; KEY may contain ':'
            pkceS256                          SHA-256(ASCII verifier) → unpadded Base64URL
            jwtHeader / jwtPayload            Decode JWT JSON without signature verification
            jwtClaim:PATH                     Payload claim via dot/array path, e.g. roles[0]
            group:NAME                        Run a project transform group (Groups menu)
            htmlDecode / htmlEncode           HTML entities (&amp; &#39; &#x27;) ↔ text; encodes & < > " '
            jsonEscape / jsonUnescape         Body of a JSON string (no quotes); \\uXXXX, surrogate pairs
            number / bool / json              JSON type, last in the chain: "{{id|number}}" sends 42 (quotes dropped);
                                              a JSON path rule writes that type. Invalid value → error
            unicodeUnescape                   \\uXXXX and \\xHH → characters; \\\\ and other backslashes kept
                                              A run of \\xHH is UTF-8 (\\xE2\\x80\\x99 → ’), else Latin-1
            gunzip / inflate[:raw]            Decompress raw bytes → raw bytes (zlib or raw deflate); max 16 MiB
                                              e.g. base64Decode → gunzip → decodeText

            Bearer example: prefix:Bearer followed by ONE space.
            Use “Add Bearer prefix” to insert it with the space preserved.
            Do not type quotes or \\s to represent that space.

            Binary image: BODY_RAW → base64Encode → prefix:data:image/png;base64,
            BODY_RAW extracts only; conversion is always an explicit transform.
            Text operations require conversion first. A raw result cannot enter a text variable.

            A failed transform skips the entire extract/inject rule and reports an error.
            Injection templates resolve first; transforms then apply to the whole value.
            """;

    private ValueTransformHelp() { }

    static JPanel controls(JTextArea transforms) {
        JPanel panel = new JPanel(new dev.nquangit.corestra.ui.component.WrapLayout(dev.nquangit.corestra.ui.component.WrapLayout.LEFT, 4, 2));
        JButton help = StyledButton.neutral("Syntax & test…");
        JButton bearer = StyledButton.neutral("Add Bearer prefix");
        help.addActionListener(event -> showTester(transforms));
        bearer.setToolTipText("Append prefix:Bearer with its required trailing space");
        bearer.addActionListener(event -> {
            String text = transforms.getText();
            transforms.append((text.isEmpty() || text.endsWith("\n") ? "" : "\n") + "prefix:Bearer ");
            transforms.requestFocusInWindow();
        });
        JButton groups = StyledButton.neutral("Groups ▾");
        groups.setToolTipText("Reuse transform chains saved in this project");
        groups.addActionListener(event -> groupsMenu(transforms).show(groups, 0, groups.getHeight()));
        panel.add(help);
        panel.add(bearer);
        panel.add(groups);
        return panel;
    }

    /** Save the current lines as a group, insert a group reference, or open the manager. */
    static JPopupMenu groupsMenu(JTextArea transforms) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem save = new JMenuItem("Save these lines as group…");
        List<String> lines = RuleEditorDialog.transformLines(transforms.getText());
        save.setEnabled(!lines.isEmpty());
        if (lines.isEmpty()) save.setToolTipText("Write the transforms first, then save them as a group");
        save.addActionListener(event -> {
            TransformGroup saved = TransformGroupsDialog.saveAs(transforms, lines);
            if (saved != null) {
                transforms.setText(TransformGroups.reference(saved.name()));
                Toast.show(transforms, "Saved group " + saved.name() + "; this rule now uses it");
            }
        });
        JMenu insert = new JMenu("Insert group");
        List<TransformGroup> groups = TransformGroups.all();
        for (TransformGroup group : groups) {
            JMenuItem item = new JMenuItem(dev.nquangit.corestra.ui.component.ChooserPopup.clip(group.name(), 40) + "   ("
                    + dev.nquangit.corestra.ui.component.ChooserPopup.clip(TransformGroupsDialog.summary(group.transforms()), 60) + ")");
            item.addActionListener(event -> {
                String text = transforms.getText();
                transforms.append((text.isEmpty() || text.endsWith("\n") ? "" : "\n") + TransformGroups.reference(group.name()));
                transforms.requestFocusInWindow();
            });
            insert.add(item);
        }
        if (groups.isEmpty()) {
            JMenuItem none = new JMenuItem("(no groups yet)");
            none.setEnabled(false);
            insert.add(none);
        }
        JMenuItem manage = new JMenuItem("Manage groups…");
        manage.addActionListener(event -> TransformGroupsDialog.show(transforms));
        menu.add(save);
        menu.add(insert);
        menu.addSeparator();
        menu.add(manage);
        return menu;
    }

    private static void showTester(JTextArea transforms) {
        JTextArea syntax = new JTextArea(SYNTAX, 19, 72);
        syntax.setEditable(false);
        syntax.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, syntax.getFont().getSize())); // columns made of spaces
        JTextArea sample = new JTextArea("example-token", 3, 72);
        JTextArea output = new JTextArea(4, 72);
        output.setEditable(false);
        JLabel status = new JLabel("Tests the current chain on this sample only.");
        JComboBox<String> inputType = new JComboBox<>(new String[]{"Text", "Raw bytes (hex)"});
        inputType.setToolTipText("For raw bytes enter hexadecimal, for example 89 50 4e 47 00 ff");
        JButton test = StyledButton.neutral("Test current transforms");
        test.addActionListener(event -> {
            ValueTransformResult result;
            try {
                result = inputType.getSelectedIndex() == 0
                        ? ValueTransformService.preview().apply(sample.getText(), RuleEditorDialog.transformLines(transforms.getText()))
                        : ValueTransformService.preview().applyBytes(HexFormat.of().parseHex(sample.getText().replaceAll("\\s+", "")),
                                RuleEditorDialog.transformLines(transforms.getText()));
            } catch (IllegalArgumentException exception) {
                status.setText("Invalid raw hex input: " + exception.getMessage());
                output.setText("");
                return;
            }
            status.setText(result.success() ? "Success — length: " + result.value().length() : result.error());
            output.setText(result.success() ? result.value() : "");
        });
        JPanel values = new JPanel(new java.awt.GridLayout(2, 1, 0, 6));
        JPanel samplePane = labelled("Sample input", new JScrollPane(sample));
        JPanel outputPane = labelled("Transformed output", new JScrollPane(output));
        values.add(samplePane);
        values.add(outputPane);
        JPanel actions = new JPanel(new BorderLayout(4, 4));
        JPanel testControls = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        testControls.add(new JLabel("Sample type"));
        testControls.add(inputType);
        testControls.add(test);
        actions.add(testControls, BorderLayout.NORTH);
        actions.add(status, BorderLayout.CENTER);
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.add(new JScrollPane(syntax), BorderLayout.NORTH);
        panel.add(values, BorderLayout.CENTER);
        panel.add(actions, BorderLayout.SOUTH);
        MessageDialogs.showMessageDialog(transforms, panel, "Value transforms", JOptionPane.PLAIN_MESSAGE);
    }

    private static JPanel labelled(String title, java.awt.Component content) {
        JPanel panel = new JPanel(new BorderLayout(0, 2));
        panel.add(dev.nquangit.corestra.ui.component.Section.header(title, null), BorderLayout.NORTH);
        panel.add(content, BorderLayout.CENTER);
        return panel;
    }
}

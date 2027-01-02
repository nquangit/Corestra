package dev.nquangit.corestra.ui.session;

import dev.nquangit.corestra.util.Groups;
import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.persistence.ProjectSettingsRepository;
import dev.nquangit.corestra.session.SessionManager;
import dev.nquangit.corestra.session.SessionSelectionConfig;
import dev.nquangit.corestra.ui.component.FormDialogs;
import dev.nquangit.corestra.ui.component.WrappedText;
import dev.nquangit.corestra.util.UniqueLabels;

import javax.swing.*;
import java.awt.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Maps PwnFox container colours to Auth Profiles: a request with a mapped {@code X-PwnFox-Color} is sent as that user,
 * like {@code X-Corestra-User}. Stored in the project's Send with session settings.
 */
final class PwnFoxColoursDialog {
    private static final String NONE = "(not mapped)";

    private PwnFoxColoursDialog() {
    }

    static void open(Component parent, ProjectSettingsRepository repository, SessionManager sessions) {
        Map<String, String> current = repository.load().sessionSelection().pwnFoxColours();
        List<AuthProfile> inUse = sessions.authProfilesInUse();
        List<AuthProfile> profiles = AuthProfile.anonymousLast(Groups.ordered(sessions.linkedAuthProfiles(), AuthProfile::group)).stream()
                .filter(profile -> inUse.contains(profile) || current.containsValue(profile.id())).toList();
        List<String> labels = UniqueLabels.of(profiles.stream()
                .map(profile -> profile.label() + (inUse.contains(profile) ? "" : " (archived)")).toList());
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0; c.gridy = 0; c.gridwidth = 2; c.fill = GridBagConstraints.HORIZONTAL; c.weightx = 1;
        c.insets = new Insets(0, 0, 8, 0);
        form.add(new WrappedText("A request from a PwnFox container carries X-PwnFox-Color. A mapped colour sends it as"
                + " that user, but only to hosts in Burp's target scope or matched by a Host condition of the session; the"
                + " header never reaches the target. Unmapped colours use the normal"
                + " session scope.", 420), c);
        c.gridwidth = 1; c.insets = new Insets(2, 0, 2, 8);
        Map<String, JComboBox<String>> combos = new LinkedHashMap<>();
        for (String colour : SessionSelectionConfig.PWNFOX_COLOURS) {
            JComboBox<String> combo = new JComboBox<>();
            combo.addItem(NONE);
            labels.forEach(combo::addItem);
            String mapped = current.get(colour);
            for (int i = 0; i < profiles.size(); i++) if (profiles.get(i).id().equals(mapped)) combo.setSelectedIndex(i + 1);
            combos.put(colour, combo);
            c.gridy++; c.gridx = 0; c.weightx = 0;
            form.add(new JLabel(colour.substring(0, 1).toUpperCase(Locale.ROOT) + colour.substring(1)), c);
            c.gridx = 1; c.weightx = 1;
            form.add(combo, c);
            List<String> skipped = mapped == null ? List.of() : sessions.pwnFoxSkippedHosts(colour);
            if (!skipped.isEmpty()) {
                c.gridy++;
                WrappedText note = new WrappedText("Sent without this session: " + String.join(", ", skipped.subList(0, Math.min(5, skipped.size())))
                        + (skipped.size() > 5 ? " and " + (skipped.size() - 5) + " more" : "") + ". Not in scope.", 320);
                note.setName("pwnFoxSkipped");
                note.setForeground(dev.nquangit.corestra.ui.component.UiPalette.Tone.WARN.foreground());
                note.setToolTipText(dev.nquangit.corestra.ui.component.Tooltips.text(String.join("\n", skipped)));
                form.add(note, c);
            }
        }
        if (!FormDialogs.showForm(parent, form, "PwnFox colours", "session.pwnfox")) return;
        Map<String, String> mapped = new LinkedHashMap<>();
        combos.forEach((colour, combo) -> {
            int index = combo.getSelectedIndex();
            if (index > 0) mapped.put(colour, profiles.get(index - 1).id());
        });
        var settings = repository.load();
        repository.save(settings.withSessionSelection(settings.sessionSelection().withPwnFoxColours(mapped)));
    }
}

package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.util.UniqueLabels;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.evaluate.EvaluationProfile;
import dev.nquangit.corestra.access.flow.AccessFlowTarget;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.scenario.ScenarioInstance;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.flow.FlowDefinition;
import dev.nquangit.corestra.flow.FlowStep;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFormattedTextField;
import javax.swing.JLabel;
import javax.swing.JLayer;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.UIManager;
import javax.swing.plaf.LayerUI;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Shared Access Testing UI helpers: id-hiding combo options, id-to-name lookups, compact forms, empty hints. */
final class AccessUi {
    static final String MISSING = "(missing)";

    private AccessUi() {
    }

    /** A combo/list item that shows a human label and keeps the id hidden. */
    record Option(String id, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    /** Builds options labelled by name; repeated names get " #1", " #2" suffixes, never the id. */
    static <T> List<Option> options(Collection<T> items, Function<T, String> id, Function<T, String> name) {
        List<T> all = List.copyOf(items);
        List<String> labels = UniqueLabels.of(all.stream().map(name).toList());
        List<Option> options = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) options.add(new Option(id.apply(all.get(i)), labels.get(i)));
        return options;
    }

    private static String label(String name) {
        return name == null || name.isBlank() ? "(unnamed)" : name.strip();
    }

    /** Keeps text that is no number in the field when the focus leaves it (by default it falls back silently). */
    static JSpinner keepsTyped(JSpinner spinner) {
        ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField().setFocusLostBehavior(JFormattedTextField.COMMIT);
        return spinner;
    }

    /** The number shown, typed or set; refuses text that is no number the field takes. */
    static Number number(JSpinner spinner, String name) {
        JFormattedTextField field = ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField();
        try {
            String text = field.getText().replaceAll("[\\s\\u00a0\\u202f]", "");
            Number value = (Number) field.getFormatter().stringToValue(text);
            // The format reads "6x" as 6 and drops a fraction; its own grouping signs and digits (3’600, ٣٦٠٠) are fine.
            java.text.ParsePosition end = new java.text.ParsePosition(0);
            Number read = ((JSpinner.NumberEditor) spinner.getEditor()).getFormat().parse(text, end);
            if (read == null || end.getIndex() < text.length() || read.doubleValue() != value.longValue()) {
                throw new java.text.ParseException(text, end.getIndex());
            }
            return value;
        } catch (java.text.ParseException refused) {
            SpinnerNumberModel range = (SpinnerNumberModel) spinner.getModel();
            throw new IllegalArgumentException(name + ": \"" + field.getText() + "\" is not a number from "
                    + ((Number) range.getMinimum()).longValue() + " to " + ((Number) range.getMaximum()).longValue());
        }
    }

    /** Creates a combo of options, optionally starting with a blank choice, with {@code selectedId} selected. */
    static JComboBox<Option> combo(List<Option> options, String blankLabel, String selectedId) {
        JComboBox<Option> combo = new JComboBox<>();
        fill(combo, options, blankLabel, selectedId);
        return combo;
    }

    /** Replaces a combo's options, keeping {@code selectedId} selected. */
    static void fill(JComboBox<Option> combo, List<Option> options, String blankLabel, String selectedId) {
        combo.removeAllItems();
        if (blankLabel != null) {
            combo.addItem(new Option("", blankLabel));
        }
        options.forEach(combo::addItem);
        select(combo, selectedId);
    }

    /**
     * Selects the option with {@code id}. An unknown non-blank id is kept as a "(missing)" option so saving
     * the form never silently drops a dangling reference.
     */
    static void select(JComboBox<Option> combo, String id) {
        String wanted = id == null ? "" : id;
        for (int index = 0; index < combo.getItemCount(); index++) {
            if (combo.getItemAt(index).id().equals(wanted)) {
                combo.setSelectedIndex(index);
                return;
            }
        }
        if (!wanted.isBlank()) {
            Option missing = new Option(wanted, MISSING);
            combo.addItem(missing);
            combo.setSelectedItem(missing);
        }
    }

    /** Returns the selected option's id, or blank. */
    static String id(JComboBox<?> combo) {
        return combo.getSelectedItem() instanceof Option option ? option.id() : "";
    }

    /** Returns the id held by a table cell that stores an {@link Option} (or a raw id string). */
    static String cellId(Object value) {
        if (value instanceof Option option) {
            return option.id();
        }
        return value == null ? "" : value.toString().strip();
    }

    /** Finds the option for {@code id}; unknown non-blank ids become "(missing)" options that keep the id. */
    static Option optionFor(List<Option> options, String id) {
        String wanted = id == null ? "" : id;
        for (Option option : options) {
            if (option.id().equals(wanted)) {
                return option;
            }
        }
        return new Option(wanted, wanted.isBlank() ? "" : MISSING);
    }

    /** Every named object id in the access workspace and Flowise flows, mapped to its display name. */
    static Map<String, String> namesById(AccessUiController controller) {
        Map<String, String> names = new LinkedHashMap<>();
        for (FlowDefinition flow : safeFlows(controller)) {
            names.put(flow.id(), dev.nquangit.corestra.flow.FlowGroups.displayName(flow));
            for (FlowStep step : flow.steps()) {
                names.putIfAbsent(step.id(), step.name());
            }
        }
        controller.authProviders().forEach(item -> names.put(item.id(), item.name() + (item.archived() ? " (archived)" : "")));
        controller.authProfiles().forEach(item -> names.put(item.id(), controller.label(item)));
        controller.dataProfiles().forEach(item -> names.put(item.id(), item.name()));
        controller.evaluationProfiles().forEach(item -> names.put(item.id(), item.name()));
        controller.templates().forEach(item -> names.put(item.id(), item.name()));
        controller.flowTargets().forEach(item -> names.put(item.id(), item.name()));
        controller.testCases().forEach(item -> names.put(item.id(), item.name()));
        controller.scenarios().forEach(item -> names.put(item.id(), item.name()));
        return names;
    }

    /** Returns the name for {@code id}, blank for a blank id, and "(missing)" for an unknown id. */
    static String name(Map<String, String> names, String id) {
        if (id == null || id.isBlank()) {
            return "";
        }
        String name = names.get(id);
        return name == null || name.isBlank() ? MISSING : name;
    }

    /** Replaces known object ids inside free text (validation messages, reasons) with quoted names. */
    static String humanize(String text, Map<String, String> names) {
        if (text == null || text.isBlank()) {
            return text == null ? "" : text;
        }
        String result = text;
        List<Map.Entry<String, String>> entries = new ArrayList<>(names.entrySet());
        entries.sort(Comparator.comparingInt((Map.Entry<String, String> entry) -> entry.getKey().length()).reversed());
        for (Map.Entry<String, String> entry : entries) {
            // shortcut: only ids of 8+ chars are replaced so short ids never rewrite ordinary words
            if (entry.getKey().length() >= 8 && !entry.getValue().isBlank() && result.contains(entry.getKey())) {
                result = result.replace(entry.getKey(), "\"" + entry.getValue() + "\"");
            }
        }
        return result;
    }

    static List<FlowDefinition> safeFlows(AccessUiController controller) {
        try {
            return controller.flows();
        } catch (RuntimeException exception) {
            return List.of();
        }
    }

    static List<Option> flowOptions(AccessUiController controller) {
        return options(safeFlows(controller), FlowDefinition::id, dev.nquangit.corestra.flow.FlowGroups::displayName);
    }

    static List<Option> stepOptions(FlowDefinition flow) {
        return flow == null ? List.of() : options(flow.steps(), FlowStep::id, FlowStep::name);
    }

    /** Auth Profiles in use, plus the archived ones a form already refers to ({@code selected} ids). */
    static List<Option> authProfileOptions(AccessUiController controller, String... selected) {
        List<String> keep = java.util.Arrays.asList(selected);
        return options(AuthProfile.anonymousLast(controller.authProfiles()).stream()
                .filter(profile -> !controller.archived(profile) || keep.contains(profile.id())).toList(),
                AuthProfile::id, controller::label);
    }

    static List<Option> dataProfileOptions(AccessUiController controller) {
        return options(controller.dataProfiles(), DataProfile::id, DataProfile::name);
    }

    static List<Option> evaluationProfileOptions(AccessUiController controller) {
        return options(controller.evaluationProfiles(), EvaluationProfile::id, EvaluationProfile::name);
    }

    static List<Option> templateOptions(AccessUiController controller) {
        return options(controller.templates(), AccessRequestTemplate::id, AccessRequestTemplate::name);
    }

    static List<Option> flowTargetOptions(AccessUiController controller) {
        return options(controller.flowTargets(), AccessFlowTarget::id, AccessFlowTarget::name);
    }

    static List<Option> testCaseOptions(AccessUiController controller) {
        return options(controller.testCases(), AccessTestCase::id, AccessTestCase::name);
    }

    static List<Option> scenarioOptions(AccessUiController controller) {
        return options(controller.scenarios(), ScenarioInstance::id, ScenarioInstance::name);
    }

    /**
     * Lays out label/field pairs in a compact grid with {@code pairsPerRow} pairs per row. A {@code null}
     * label makes the field span the rest of its row; a label of {@code ""} leaves the label cell empty.
     */
    static JPanel grid(int pairsPerRow, Object... labelsAndFields) {
        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.insets = new Insets(3, 4, 3, 4);
        constraints.anchor = GridBagConstraints.WEST;
        int column = 0;
        int row = 0;
        for (int index = 0; index + 1 < labelsAndFields.length; index += 2) {
            Object label = labelsAndFields[index];
            JComponent field = (JComponent) labelsAndFields[index + 1];
            boolean span = label == null;
            if (span && column > 0) {
                row++;
                column = 0;
            }
            constraints.gridy = row;
            constraints.gridx = column * 2;
            constraints.gridwidth = 1;
            constraints.weightx = 0;
            constraints.fill = GridBagConstraints.NONE;
            JLabel text = new JLabel(span ? "" : label.toString());
            text.setLabelFor(field);
            panel.add(text, constraints);
            constraints.gridx = column * 2 + 1;
            constraints.gridwidth = span ? pairsPerRow * 2 - 1 : 1;
            constraints.weightx = 1;
            constraints.fill = GridBagConstraints.HORIZONTAL;
            panel.add(field, constraints);
            column = span ? pairsPerRow : column + 1;
            if (column >= pairsPerRow) {
                column = 0;
                row++;
            }
        }
        return panel;
    }
}

package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.evaluate.EvaluationProfile;
import dev.nquangit.corestra.access.flow.AccessFlowTarget;
import dev.nquangit.corestra.access.matrix.AccessTestCase;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.ui.component.EnabledToggle;
import dev.nquangit.corestra.ui.component.MessageDialogs;
import dev.nquangit.corestra.ui.component.Toast;
import dev.nquangit.corestra.ui.component.UndoSlot;

import javax.swing.JOptionPane;
import javax.swing.JTable;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;

/**
 * Delete of the Access lists: at once with Undo while nothing else is lost, else asked first, naming what uses the
 * record or what goes with it.
 */
final class Deletions {
    /** Asks before deleting ({@code message}, verb button); true = go ahead. Replaced in tests. */
    interface Confirm {
        boolean ask(Component anchor, String message, String verb);
    }

    static Confirm confirm = (anchor, message, verb) -> MessageDialogs.showOptionDialog(anchor, message, verb,
            JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, new Object[]{verb, "Keep"}, "Keep") == 0;

    private Deletions() {
    }

    /** Deletes {@code chosen} records of one kind; {@code idColumn} is the table's model column with their ids. */
    static void delete(JTable table, int idColumn, UndoSlot slot, AccessUiController controller, List<?> chosen, Runnable refresh) {
        if (chosen.isEmpty()) return;
        String what = chosen.size() == 1 ? kind(chosen.getFirst()) + " \"" + name(chosen.getFirst()) + "\""
                : chosen.size() + " " + kind(chosen.getFirst()) + "s";
        int runs = 0;
        List<String> users = new ArrayList<>();
        for (Object record : chosen) {
            if (record instanceof AccessTestCase row) runs += controller.resultHistory(row.id()).size();
            else users.addAll(users(record, controller));
        }
        String verb = "Delete " + (chosen.size() == 1 ? kind(chosen.getFirst()) : what);
        if (runs > 0 && !confirm.ask(table, "Delete " + what + "?\n" + (runs == 1 ? "Its result" : "Its " + runs + " kept results")
                + " with the evidence and any saved finding draft go too. This cannot be undone.", verb)) return;
        if (!users.isEmpty() && !confirm.ask(table, "Delete " + what + "?\nStill used by "
                + EnabledToggle.names(users.stream().distinct().toList()) + ": those stop working until they use another one.", verb)) return;

        List<?> before = controller.sameKind(chosen.getFirst());
        List<Object> deleted = new ArrayList<>();
        String problem = "";
        for (Object record : chosen) {
            try {
                if (delete(record, controller)) deleted.add(record);
            } catch (RuntimeException refused) {
                problem = refused.getMessage();
            }
        }
        refresh.run();
        if (!problem.isEmpty()) Toast.error(table, "Not deleted: " + problem);
        if (deleted.isEmpty()) return;
        String done = "Deleted " + (deleted.size() == chosen.size() ? what : deleted.size() + " of " + what);
        if (runs > 0) Toast.info(table, done);
        else offer(table, idColumn, slot, controller, done, before, deleted, refresh);
    }

    private static void offer(JTable table, int idColumn, UndoSlot slot, AccessUiController controller, String done,
                              List<?> before, List<?> deleted, Runnable refresh) {
        slot.offer(table, done, () -> {
            try {
                controller.restoreDeleted(before, deleted);
            } catch (IllegalStateException locked) { // a plan runs: the undo stays available
                offer(table, idColumn, slot, controller, done, before, deleted, refresh);
                Toast.error(table, "Not restored: " + locked.getMessage());
                return;
            } catch (IllegalArgumentException exists) {
                Toast.error(table, "Not restored: " + exists.getMessage());
                return;
            }
            refresh.run();
            AccessTables.selectId(table, idColumn, AccessUiController.recordId(deleted.getFirst()));
        });
    }

    /** Names of the records that refer to {@code record}. */
    static List<String> users(Object record, AccessUiController controller) {
        String id = AccessUiController.recordId(record);
        List<String> users = new ArrayList<>();
        for (AccessTestCase row : controller.testCases()) {
            boolean uses = switch (record) {
                case DataProfile d -> id.equals(row.target().dataProfileId())
                        || row.postChecks().stream().anyMatch(check -> id.equals(check.dataProfileId()));
                case AccessRequestTemplate t -> id.equals(row.templateId())
                        || row.postChecks().stream().anyMatch(check -> id.equals(check.templateId()));
                case EvaluationProfile e -> id.equals(row.evaluationProfileId());
                case AccessFlowTarget f -> id.equals(row.flowTargetId());
                default -> false;
            };
            if (uses) users.add("Matrix row " + row.name());
        }
        if (record instanceof DataProfile) controller.scenarios().stream().filter(s -> id.equals(s.ownerDataProfileId()))
                .forEach(s -> users.add("scenario " + s.name()));
        return users;
    }

    private static boolean delete(Object record, AccessUiController controller) {
        String id = AccessUiController.recordId(record);
        return switch (record) {
            case DataProfile d -> controller.deleteDataProfile(id);
            case EvaluationProfile e -> controller.deleteEvaluationProfile(id);
            case AccessRequestTemplate t -> controller.deleteTemplate(id);
            case AccessFlowTarget f -> controller.deleteFlowTarget(id);
            default -> controller.deleteTestCase(id);
        };
    }

    private static String kind(Object record) {
        return switch (record) {
            case DataProfile d -> "data profile";
            case EvaluationProfile e -> "evaluation profile";
            case AccessRequestTemplate t -> "template";
            case AccessFlowTarget f -> "flow target";
            default -> "row";
        };
    }

    private static String name(Object record) {
        return switch (record) {
            case DataProfile d -> d.name();
            case EvaluationProfile e -> e.name();
            case AccessRequestTemplate t -> t.name();
            case AccessFlowTarget f -> f.name();
            default -> ((AccessTestCase) record).name();
        };
    }
}

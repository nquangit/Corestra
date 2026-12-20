package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.ui.component.UniqueLabels;

import javax.swing.DefaultListSelectionModel;
import javax.swing.ListModel;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Pure grouping and non-header selection behavior for the Auth Profile list. */
final class ProfileRows {
    static final String MANUAL_KEY = "manual";
    static final String UNKNOWN_KEY = "unknown";

    /**
     * Group heading. {@code key} = provider id, {@link #MANUAL_KEY} or {@link #UNKNOWN_KEY};
     * {@code profiles} are the group's members (also when collapsed, for the heading's summary).
     */
    record Header(String title, AuthProvider providerOrNull, int count, String key, boolean collapsed,
                  List<AuthProfile> profiles) {
        Header(String title, AuthProvider providerOrNull, int count) {
            this(title, providerOrNull, count, title, false, List.of());
        }
    }

    /**
     * Empty card cell in the card layout: fills the rest of a heading's row ({@code owner} = that heading, so a
     * click there folds the group too) or the end of a group's last row ({@code owner} null).
     */
    record Spacer(Header owner) { }

    private ProfileRows() { }

    static List<Object> rows(List<AuthProvider> providers, List<AuthProfile> profiles) {
        return rows(providers, profiles, Set.of(), 1);
    }

    /**
     * Rows of the list. {@code collapsed} = group keys shown as a heading only. {@code columns} > 1 = card layout
     * (JList HORIZONTAL_WRAP): every heading starts a row and fills it with spacers, every group ends its last row
     * with spacers, so groups never share a row.
     */
    static List<Object> rows(List<AuthProvider> providers, List<AuthProfile> profiles, Set<String> collapsed,
                             int columns) {
        List<AuthProvider> safeProviders = providers == null ? List.of() : providers;
        List<AuthProfile> safeProfiles = profiles == null ? List.of() : profiles;
        List<Object> rows = new ArrayList<>();
        Set<String> known = new LinkedHashSet<>();
        Comparator<AuthProfile> names = Comparator.comparing(AuthProfile::name, String.CASE_INSENSITIVE_ORDER);
        List<String> providerLabels = UniqueLabels.of(safeProviders.stream().map(AuthProvider::name).toList());
        for (int providerIndex = 0; providerIndex < safeProviders.size(); providerIndex++) {
            AuthProvider provider = safeProviders.get(providerIndex);
            known.add(provider.id());
            // The provider's Anonymous profile goes last: it is the same in every group and rarely edited.
            List<AuthProfile> group = safeProfiles.stream()
                    .filter(profile -> provider.id().equals(profile.providerId())
                            || profile.anonymous() && provider.id().equals(profile.anonymousOf()))
                    .sorted(Comparator.comparing((AuthProfile profile) -> profile.anonymous()).thenComparing(names))
                    .toList();
            add(rows, providerLabels.get(providerIndex), provider, provider.id(), group, collapsed, columns);
        }
        add(rows, "Manual", null, MANUAL_KEY, safeProfiles.stream()
                .filter(profile -> AuthProfile.MANUAL_PROVIDER_ID.equals(profile.providerId())).sorted(names).toList(),
                collapsed, columns);
        add(rows, "Unknown provider", null, UNKNOWN_KEY, safeProfiles.stream()
                .filter(profile -> !AuthProfile.MANUAL_PROVIDER_ID.equals(profile.providerId()))
                .filter(profile -> !known.contains(profile.anonymous() ? profile.anonymousOf() : profile.providerId()))
                .sorted(names).toList(), collapsed, columns);
        return List.copyOf(rows);
    }

    private static void add(List<Object> rows, String title, AuthProvider provider, String key,
                            List<AuthProfile> profiles, Set<String> collapsed, int columns) {
        if (profiles.isEmpty()) return;
        boolean folded = collapsed.contains(key);
        Header header = new Header(title + " · " + profiles.size(), provider, profiles.size(), key, folded, profiles);
        rows.add(header);
        int cols = Math.max(1, columns);
        for (int i = 1; i < cols; i++) rows.add(new Spacer(header));
        if (folded) return;
        rows.addAll(profiles);
        for (int i = profiles.size() % cols; i > 0 && i < cols; i++) rows.add(new Spacer(null));
    }

    /** The heading a click at this row folds, or null (a profile or an end-of-group spacer). */
    static Header headerOf(Object row) {
        if (row instanceof Header header) return header;
        return row instanceof Spacer spacer ? spacer.owner() : null;
    }

    /** Selection model that walks past group headers and spacers instead of selecting them. */
    static final class SelectionModel extends DefaultListSelectionModel {
        private final ListModel<?> model;

        SelectionModel(ListModel<?> model) {
            this.model = model;
            setSelectionMode(SINGLE_SELECTION);
        }

        @Override
        public void setSelectionInterval(int index0, int index1) {
            int target = selectable(index1);
            if (target >= 0) super.setSelectionInterval(target, target);
        }

        @Override
        public void addSelectionInterval(int index0, int index1) {
            setSelectionInterval(index0, index1);
        }

        private int selectable(int requested) {
            if (requested < 0 || requested >= model.getSize()) return -1;
            if (model.getElementAt(requested) instanceof AuthProfile) return requested;
            int lead = getLeadSelectionIndex();
            int direction = lead >= 0 && requested < lead ? -1 : 1;
            for (int index = requested + direction; index >= 0 && index < model.getSize(); index += direction) {
                if (model.getElementAt(index) instanceof AuthProfile) return index;
            }
            return lead;
        }
    }
}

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
    record Header(String title, AuthProvider providerOrNull, int count) { }

    private ProfileRows() { }

    static List<Object> rows(List<AuthProvider> providers, List<AuthProfile> profiles) {
        List<AuthProvider> safeProviders = providers == null ? List.of() : providers;
        List<AuthProfile> safeProfiles = profiles == null ? List.of() : profiles;
        List<Object> rows = new ArrayList<>();
        Set<String> known = new LinkedHashSet<>();
        Comparator<AuthProfile> names = Comparator.comparing(AuthProfile::name, String.CASE_INSENSITIVE_ORDER);
        List<String> providerLabels = UniqueLabels.of(safeProviders.stream().map(AuthProvider::name).toList());
        for (int providerIndex = 0; providerIndex < safeProviders.size(); providerIndex++) {
            AuthProvider provider = safeProviders.get(providerIndex);
            known.add(provider.id());
            List<AuthProfile> group = safeProfiles.stream()
                    .filter(profile -> provider.id().equals(profile.providerId())
                            || profile.anonymous() && provider.id().equals(profile.anonymousOf()))
                    .sorted(Comparator.comparing((AuthProfile profile) -> !profile.anonymous()).thenComparing(names))
                    .toList();
            add(rows, providerLabels.get(providerIndex), provider, group);
        }
        add(rows, "Manual", null, safeProfiles.stream()
                .filter(profile -> AuthProfile.MANUAL_PROVIDER_ID.equals(profile.providerId())).sorted(names).toList());
        add(rows, "Unknown provider", null, safeProfiles.stream()
                .filter(profile -> !AuthProfile.MANUAL_PROVIDER_ID.equals(profile.providerId()))
                .filter(profile -> !known.contains(profile.anonymous() ? profile.anonymousOf() : profile.providerId()))
                .sorted(names).toList());
        return List.copyOf(rows);
    }

    private static void add(List<Object> rows, String title, AuthProvider provider, List<AuthProfile> profiles) {
        if (profiles.isEmpty()) return;
        rows.add(new Header(title + " · " + profiles.size(), provider, profiles.size()));
        rows.addAll(profiles);
    }

    /** Selection model that walks past group headers instead of selecting them. */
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
            if (!(model.getElementAt(requested) instanceof Header)) return requested;
            int lead = getLeadSelectionIndex();
            int direction = lead >= 0 && requested < lead ? -1 : 1;
            for (int index = requested + direction; index >= 0 && index < model.getSize(); index += direction) {
                if (!(model.getElementAt(index) instanceof Header)) return index;
            }
            return lead;
        }
    }
}

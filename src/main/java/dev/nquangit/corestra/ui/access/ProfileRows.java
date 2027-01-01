package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.auth.AuthProvider;
import dev.nquangit.corestra.util.UniqueLabels;

import javax.swing.DefaultListSelectionModel;
import javax.swing.ListModel;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure grouping and non-header selection behavior for the Auth Profile list. */
final class ProfileRows {
    static final String MANUAL_KEY = "manual";
    static final String UNKNOWN_KEY = "unknown";
    /** Last group; the only one folded by default, so its key in the folded set means "open". */
    static final String ARCHIVED_KEY = "archived";
    private static final String GROUP_PREFIX = "group:";

    /** Heading key of a group (company); upper and lower case are the same group. */
    static String groupKey(String group) {
        return GROUP_PREFIX + group.toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Group heading. {@code key} = {@link #groupKey}, provider id, {@link #MANUAL_KEY} or {@link #UNKNOWN_KEY};
     * {@code profiles} are the group's members (also when collapsed, for the heading's summary).
     */
    record Header(String title, AuthProvider providerOrNull, int count, String key, boolean collapsed,
                  List<AuthProfile> profiles) {
        Header(String title, AuthProvider providerOrNull, int count) {
            this(title, providerOrNull, count, title, false, List.of());
        }

        /** The group (company) this heading stands for, "" for a provider's heading. */
        String group() {
            return key.startsWith(GROUP_PREFIX) ? title : "";
        }
    }

    private ProfileRows() { }

    static List<Object> rows(List<AuthProvider> providers, List<AuthProfile> profiles) {
        return rows(providers, profiles, Set.of());
    }

    /** Rows of the list, the user's own groups first, who is in none under their provider: each group's heading, then its profiles unless its key is in {@code collapsed}. */
    static List<Object> rows(List<AuthProvider> providers, List<AuthProfile> profiles, Set<String> collapsed) {
        List<AuthProvider> safeProviders = providers == null ? List.of() : providers;
        Map<String, String> archived = archivedNotes(safeProviders, profiles);
        List<AuthProfile> managed = profiles == null ? List.of()
                : profiles.stream().filter(profile -> !profile.anonymous()).toList(); // one per provider, nothing to manage
        List<AuthProfile> active = managed.stream().filter(profile -> !archived.containsKey(profile.id())).toList();
        List<AuthProfile> safeProfiles = active.stream().filter(profile -> profile.group().isEmpty()).toList();
        List<Object> rows = new ArrayList<>();
        Set<String> known = new LinkedHashSet<>();
        Comparator<AuthProfile> names = Comparator.comparing(AuthProfile::name, String.CASE_INSENSITIVE_ORDER);
        Map<String, List<AuthProfile>> groups = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        active.stream().filter(profile -> !profile.group().isEmpty())
                .forEach(profile -> groups.computeIfAbsent(profile.group(), name -> new ArrayList<>()).add(profile));
        groups.forEach((name, members) -> add(rows, name, null, groupKey(name), members.stream().sorted(names).toList(), collapsed));
        List<String> providerLabels = UniqueLabels.of(safeProviders.stream().map(AuthProvider::name).toList());
        for (int providerIndex = 0; providerIndex < safeProviders.size(); providerIndex++) {
            AuthProvider provider = safeProviders.get(providerIndex);
            known.add(provider.id());
            List<AuthProfile> group = safeProfiles.stream()
                    .filter(profile -> provider.id().equals(profile.providerId())).sorted(names).toList();
            add(rows, providerLabels.get(providerIndex), provider, provider.id(), group, collapsed);
        }
        add(rows, "Manual", null, MANUAL_KEY, safeProfiles.stream()
                .filter(profile -> AuthProfile.MANUAL_PROVIDER_ID.equals(profile.providerId())).sorted(names).toList(),
                collapsed);
        add(rows, "Unknown provider", null, UNKNOWN_KEY, safeProfiles.stream()
                .filter(profile -> !AuthProfile.MANUAL_PROVIDER_ID.equals(profile.providerId()))
                .filter(profile -> !known.contains(profile.providerId()))
                .sorted(names).toList(), collapsed);
        List<AuthProfile> away = managed.stream().filter(profile -> archived.containsKey(profile.id())).sorted(names).toList();
        if (!away.isEmpty()) {
            boolean open = collapsed.contains(ARCHIVED_KEY);
            rows.add(new Header("Archived", null, away.size(), ARCHIVED_KEY, !open, List.of()));
            if (open) rows.addAll(away);
        }
        return List.copyOf(rows);
    }

    /** What the lists call a profile's Auth Provider; {@code providers} by id. */
    static String providerName(AuthProfile profile, Map<?, ?> providers) {
        return providers.get(profile.providerId()) instanceof AuthProvider known ? known.name()
                : AuthProfile.MANUAL_PROVIDER_ID.equals(profile.providerId()) ? "Manual" : "Unknown provider";
    }

    /** Archived profiles: id → "archived", or "with provider X" when only the Auth Provider is archived. */
    static Map<String, String> archivedNotes(List<AuthProvider> providers, List<AuthProfile> profiles) {
        Map<String, AuthProvider> byId = new HashMap<>();
        if (providers != null) providers.forEach(provider -> byId.put(provider.id(), provider));
        Map<String, String> notes = new HashMap<>();
        if (profiles != null) profiles.stream().filter(profile -> !profile.archivedReason(byId::get).isEmpty())
                .forEach(profile -> notes.put(profile.id(), profile.archived() ? "archived"
                        : "with provider " + byId.get(profile.anonymous() ? profile.anonymousOf() : profile.providerId()).name()));
        return notes;
    }

    private static void add(List<Object> rows, String title, AuthProvider provider, String key,
                            List<AuthProfile> profiles, Set<String> collapsed) {
        if (profiles.isEmpty()) return;
        boolean folded = collapsed.contains(key);
        rows.add(new Header(title, provider, profiles.size(), key, folded, profiles));
        if (!folded) rows.addAll(profiles);
    }

    /** Selection model that walks past open groups' headings; the heading of a folded group can be selected, it stands in for its profiles. */
    static final class SelectionModel extends DefaultListSelectionModel implements dev.nquangit.corestra.ui.component.RowMore.Headings {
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

        @Override
        public boolean heading(int index) {
            return !(model.getElementAt(index) instanceof AuthProfile);
        }

        private int selectable(int requested) {
            if (requested < 0 || requested >= model.getSize()) return -1;
            if (stops(requested)) return requested;
            int lead = getLeadSelectionIndex();
            int direction = lead >= 0 && requested < lead ? -1 : 1;
            for (int index = requested + direction; index >= 0 && index < model.getSize(); index += direction) {
                if (stops(index)) return index;
            }
            return lead;
        }

        private boolean stops(int index) {
            return !(model.getElementAt(index) instanceof Header header) || header.collapsed();
        }
    }
}

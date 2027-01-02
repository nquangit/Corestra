package dev.nquangit.corestra.actions;

import dev.nquangit.corestra.auth.AuthProfile;
import dev.nquangit.corestra.util.Groups;
import dev.nquangit.corestra.util.UniqueLabels;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/**
 * An Auth Profile as the popups show it. Two users may have one name in two groups: {@link #label} is unique (also with what {@link #row} adds), {@link #shown}
 * only below {@link #heading}.
 *
 * @param heading the group heading, null while no profile has a group
 */
public record People(AuthProfile profile, String shown, String label, String heading) {
    /** Group by group, who is in none last; in profile order without groups. */
    public static List<People> of(List<AuthProfile> profiles) {
        boolean grouped = Groups.used(profiles, AuthProfile::group);
        List<AuthProfile> ordered = Groups.ordered(profiles, AuthProfile::group);
        List<String> labels = UniqueLabels.of(ordered.stream().map(AuthProfile::label).toList());
        List<People> people = new ArrayList<>();
        java.util.Set<String> taken = new java.util.HashSet<>(); // "maker" in the role "admin" and a user called "maker (admin)"
        for (int start = 0, end; start < ordered.size(); start = end) {
            String group = ordered.get(start).group();
            end = start;
            while (end < ordered.size() && ordered.get(end).group().equalsIgnoreCase(group)) end++;
            List<String> names = UniqueLabels.of(ordered.subList(start, end).stream().map(AuthProfile::name).toList());
            int from = start;
            IntStream.range(0, names.size()).forEach(i -> {
                String label = labels.get(from + i);
                People person = new People(ordered.get(from + i), names.get(i), label, grouped ? Groups.heading(group) : null);
                for (int n = 2; !taken.add(person.row(person.label())); n++) person = new People(person.profile(), person.shown(), label + " #" + n, person.heading());
                people.add(person);
            });
        }
        return people;
    }

    /** {@code name} (role), marked when the profile is off. */
    public String row(String name) {
        return name + (profile.role().isBlank() ? "" : " (" + profile.role() + ")") + (profile.enabled() ? "" : "  (off)");
    }
}

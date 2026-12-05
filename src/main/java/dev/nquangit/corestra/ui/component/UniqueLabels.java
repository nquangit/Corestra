package dev.nquangit.corestra.ui.component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Display labels that never expose ids: repeated names get an ordinal suffix ("Login #2"). */
public final class UniqueLabels {
    private UniqueLabels() {
    }

    /** Returns one label per name, in order; blank names become "(unnamed)". */
    public static List<String> of(List<String> names) {
        List<String> cleaned = names.stream()
                .map(name -> name == null || name.isBlank() ? "(unnamed)" : name.strip())
                .toList();
        Map<String, Integer> totals = new HashMap<>();
        cleaned.forEach(name -> totals.merge(name, 1, Integer::sum));
        Map<String, Integer> seen = new HashMap<>();
        List<String> labels = new ArrayList<>();
        for (String name : cleaned) {
            int ordinal = seen.merge(name, 1, Integer::sum);
            labels.add(totals.get(name) > 1 ? name + " #" + ordinal : name);
        }
        return List.copyOf(labels);
    }
}

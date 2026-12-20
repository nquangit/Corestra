package dev.nquangit.corestra.ui.access;

import dev.nquangit.corestra.access.data.DataProfile;
import dev.nquangit.corestra.access.matrix.RunStatus;
import dev.nquangit.corestra.access.result.AccessTestResult;
import dev.nquangit.corestra.access.result.Verdict;
import dev.nquangit.corestra.access.template.AccessRequestTemplate;
import dev.nquangit.corestra.access.template.OperationMetadata;
import dev.nquangit.corestra.variable.ScopedVariableRef;
import dev.nquangit.corestra.flow.StoredRequestTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AccessStepsTest {
    private static final AccessSteps.Counts EMPTY = new AccessSteps.Counts(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

    @Test
    void emptyStepsShowTheirNumberAndAHint() {
        assertEquals(new AccessSteps.Meta("1", "none yet", false), AccessSteps.meta(AccessSteps.Step.DATA, EMPTY));
        assertEquals(new AccessSteps.Meta("3", "optional", false), AccessSteps.meta(AccessSteps.Step.FLOW_TARGETS, EMPTY));
        assertEquals(new AccessSteps.Meta("6", "no runs yet", false), AccessSteps.meta(AccessSteps.Step.RESULTS, EMPTY));
        assertEquals("?", AccessSteps.meta(AccessSteps.Step.GUIDE, EMPTY).badge());
    }

    @Test
    void filledStepsAreCheckedAndProblemsUseTheBadTone() {
        AccessSteps.Counts counts = new AccessSteps.Counts(1, 14, 0, 2, 2, 1, 36, 30, 36, 3, 2);
        assertEquals(new AccessSteps.Meta("✓", "1 profile", false), AccessSteps.meta(AccessSteps.Step.DATA, counts));
        assertEquals(new AccessSteps.Meta("✓", "14 · 2 unresolved", true), AccessSteps.meta(AccessSteps.Step.TEMPLATES, counts));
        assertEquals(new AccessSteps.Meta("✓", "36 rows · 30 enabled", false), AccessSteps.meta(AccessSteps.Step.MATRIX, counts));
        assertEquals(new AccessSteps.Meta("✓", "36 · 3 suspicious", true), AccessSteps.meta(AccessSteps.Step.RESULTS, counts));
    }

    @Test
    void templatesAreUnresolvedWhenNoDataProfileHasTheirKey() {
        AccessRequestTemplate known = template("t1", "data.orderId");
        AccessRequestTemplate unknown = template("t2", "data.couponId");
        DataProfile alice = new DataProfile("d1", "Alice", "", Map.of("orderId", "5012"), true);
        AccessTestResult suspicious = new AccessTestResult("r1", "c1", RunStatus.COMPLETED, Verdict.SUSPICIOUS, "",
                1L, 2L, "", "", List.of());

        AccessSteps.Counts counts = AccessSteps.counts(List.of(alice), List.of(known, unknown), 0, 0, List.of(),
                List.of(suspicious));

        assertEquals(1, counts.unresolvedTemplates());
        assertEquals(1, counts.suspicious());
    }

    private static AccessRequestTemplate template(String id, String placeholder) {
        return new AccessRequestTemplate(id, id,
                new StoredRequestTemplate("GET", "https", "example.test", 443, "/{{" + placeholder + "}}", List.of(), ""),
                Set.of(ScopedVariableRef.parse(placeholder)), OperationMetadata.unknown(), "", "", "", true);
    }
}

package com.coupleai.coupleai.beinema.counseling;

/** Conservative time budget for answering and discussing one exploratory questionnaire. */
final class ElikaAssessmentTiming {
    private ElikaAssessmentTiming() {}

    static int minimumMinutes(String id, AssessmentService bank) {
        if (id == null || id.isBlank()) return Integer.MAX_VALUE;
        if ("DOSSIER".equals(id)) return 0;
        var legacy = ElikaKit.test(id);
        if (legacy.isPresent()) return legacy.orElseThrow().minutes() + 5;
        if (bank != null && bank.enabled()) {
            var definition = bank.definitionForDecision(id);
            if (definition.isPresent()) {
                // About four answers per minute, with at least five minutes left to interpret.
                return (definition.orElseThrow().items().size() + 3) / 4 + 5;
            }
        }
        return Integer.MAX_VALUE;
    }
}

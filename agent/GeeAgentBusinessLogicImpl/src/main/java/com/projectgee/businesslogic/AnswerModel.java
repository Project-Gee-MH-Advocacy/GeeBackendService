package com.projectgee.businesslogic;

import com.projectgee.oracle.FactCheckerOracle.Audit;
import com.projectgee.orchestration.AgentOrchestrator.Draft;
import com.projectgee.orchestration.AgentOrchestrator.Passage;
import com.projectgee.rpc.v1.RpcFormat;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Both operations get the remaining total budget. Implementations must disable automatic retries. */
public final class AnswerModel {
    private AnswerModel() {}

    public record Generation(String instruction, String question, String style, List<Passage> sources) {
        public Generation {
            sources = List.copyOf(sources);
            RpcFormat.require("generation", Map.of("instruction", instruction, "question", question,
                    "style", style, "sources", passages(sources)));
        }

        @Override public String toString() { return "Generation[redacted]"; }
    }

    public record Review(String instruction, String question, Draft candidate, List<Passage> originals) {
        public Review {
            originals = List.copyOf(originals);
            RpcFormat.require("review", Map.of("instruction", instruction, "question", question,
                    "candidate", Map.of("segments", candidate.segments(), "ask", candidate.ask(),
                            "citations", candidate.citations()), "originals", passages(originals)));
        }

        @Override public String toString() { return "Review[redacted]"; }
    }

    private static List<Map<String, String>> passages(List<Passage> originals) {
        return originals.stream().map(p -> Map.of("id", p.id(), "edition", p.edition(), "text", p.text())).toList();
    }

    static Audit checked(Audit audit) {
        // Reject oversized replies before allocating a map for each claim.
        if (audit == null || audit.rows() == null || audit.rows().size() > 12) {
            throw new IllegalArgumentException("Invalid audit");
        }
        RpcFormat.require("audit", Map.of("relevant", audit.relevant(), "safe", audit.safe(), "ask", audit.ask(),
                "rows", audit.rows().stream().map(row -> Map.of("segment", row.segment(),
                        "verdict", row.verdict(), "passageId", row.passageId())).toList()));
        return audit;
    }

    @FunctionalInterface
    public interface Drafter {
        Draft draft(Generation request, Duration remaining) throws Exception;
    }

    @FunctionalInterface
    public interface Reviewer {
        Audit review(Review request, Duration remaining) throws Exception;
    }
}

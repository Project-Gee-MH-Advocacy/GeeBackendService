package com.projectgee.businesslogic;

import com.projectgee.oracle.FactCheckerOracle.Audit;
import com.projectgee.orchestration.AgentOrchestrator.Draft;
import com.projectgee.orchestration.AgentOrchestrator.Passage;
import java.time.Duration;
import java.util.List;

/** Both operations get the remaining total budget. Implementations must disable automatic retries. */
public final class AnswerModel {
    private AnswerModel() {}

    public record Generation(String instruction, String question, String style, List<Passage> sources) {
        public Generation {
            sources = List.copyOf(sources);
        }

        @Override public String toString() { return "Generation[redacted]"; }
    }

    public record Review(String instruction, String question, Draft candidate, List<Passage> originals) {
        public Review {
            originals = List.copyOf(originals);
        }

        @Override public String toString() { return "Review[redacted]"; }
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

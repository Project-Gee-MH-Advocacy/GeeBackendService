package com.projectgee.businesslogic;

import com.projectgee.oracle.FactCheckerOracle;
import com.projectgee.orchestration.AgentOrchestrator;
import com.projectgee.orchestration.AgentOrchestrator.Draft;
import com.projectgee.orchestration.AgentOrchestrator.Passage;
import com.projectgee.orchestration.AgentOrchestrator.Selection;
import com.projectgee.orchestration.AgentOrchestrator.Verdict;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** A positive model review alone cannot release a draft. Oracle also checks the original edition. */
record VerifiedAnswer(PromptLibrary prompts, AnswerModel.Reviewer reviewer, Map<Integer, String> labels)
        implements AgentOrchestrator.Checker {
    VerifiedAnswer {
        labels = Map.copyOf(labels);
    }

    @Override
    public Verdict verify(Selection choice, List<Passage> evidence, Draft draft, Duration remaining) throws Exception {
        List<Passage> original = evidence.stream()
                .filter(passage -> draft.citations().contains(passage.id().split(":", 2)[0])).toList();
        AnswerModel.Review request = new AnswerModel.Review(prompts.verification(draft.citations().contains("form")),
                prompts.question(choice, labels), draft, original);
        var audit = AnswerModel.checked(reviewer.review(request, remaining));
        var passages = evidence.stream()
                .map(p -> new FactCheckerOracle.Passage(p.id(), p.edition(), p.text())).toList();
        var candidate = new FactCheckerOracle.Draft(draft.segments(), draft.ask(), draft.citations());
        var decision = FactCheckerOracle.verify(choice.edition(), passages, candidate, audit);
        return new Verdict(decision.accepted(), decision.supportedClaims(),
                decision.totalClaims(), decision.passageIds());
    }
}

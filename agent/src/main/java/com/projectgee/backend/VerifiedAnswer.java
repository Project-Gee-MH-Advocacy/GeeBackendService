package com.projectgee.backend;

import com.projectgee.oracle.FactCheckerOracle;
import com.projectgee.orchestration.AgentOrchestrator;
import com.projectgee.orchestration.AgentOrchestrator.Draft;
import com.projectgee.orchestration.AgentOrchestrator.Passage;
import com.projectgee.orchestration.AgentOrchestrator.Selection;
import com.projectgee.orchestration.AgentOrchestrator.Verdict;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Receives a trusted catalogue mapping, never user-supplied topic labels. */
final class VerifiedAnswer implements AgentOrchestrator.Generator, AgentOrchestrator.Checker {
    private final PromptLibrary prompts;
    private final AnswerModel model;
    private final Map<Integer, String> labels;

    VerifiedAnswer(PromptLibrary prompts, AnswerModel model, Map<Integer, String> labels) {
        this.prompts = prompts;
        this.model = model;
        this.labels = Map.copyOf(labels);
    }

    private String question(Selection choice) {
        List<String> topics = choice.topics().stream().map(labels::get).toList();
        if (topics.stream().anyMatch(java.util.Objects::isNull)) throw new IllegalArgumentException("Unknown topic");
        return prompts.question(choice.intent(), topics);
    }

    @Override
    public Draft generate(Selection choice, List<Passage> evidence, Duration remaining) throws Exception {
        boolean multiple = choice.topics().size() > 1;
        AnswerModel.Generation input = new AnswerModel.Generation(prompts.generation(multiple),
                question(choice), prompts.style(choice.style()), evidence);
        Draft draft = model.draft(input, remaining);
        if (!multiple && draft.citations().size() != 1) throw new IllegalArgumentException("Invalid single answer");
        return draft;
    }

    @Override
    public Verdict verify(Selection choice, List<Passage> evidence, Draft draft, Duration remaining) throws Exception {
        List<Passage> original = evidence.stream()
                .filter(passage -> draft.citations().contains(passage.id().split(":", 2)[0])).toList();
        AnswerModel.Review request = new AnswerModel.Review(prompts.verification(draft.citations().contains("form")),
                question(choice), draft, original);
        var audit = model.review(request, remaining);
        var passages = evidence.stream()
                .map(p -> new FactCheckerOracle.Passage(p.id(), p.edition(), p.text())).toList();
        var candidate = new FactCheckerOracle.Draft(draft.segments(), draft.ask(), draft.citations());
        var decision = FactCheckerOracle.verify(choice.edition(), passages, candidate, audit);
        return new Verdict(decision.accepted(), decision.supportedClaims(),
                decision.totalClaims(), decision.passageIds());
    }
}

package com.projectgee.businesslogic;

import com.projectgee.orchestration.AgentOrchestrator;
import com.projectgee.orchestration.AgentOrchestrator.Draft;
import com.projectgee.orchestration.AgentOrchestrator.Passage;
import com.projectgee.orchestration.AgentOrchestrator.Selection;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Only this adapter can request a draft. Topic labels come from the trusted catalogue. */
record DraftGenerator(PromptLibrary prompts, AnswerModel.Drafter drafter, Map<Integer, String> labels)
        implements AgentOrchestrator.Generator {
    DraftGenerator {
        labels = Map.copyOf(labels);
    }

    @Override
    public Draft generate(Selection choice, List<Passage> evidence, Duration remaining) throws Exception {
        boolean multiple = choice.topics().size() > 1;
        AnswerModel.Generation input = new AnswerModel.Generation(prompts.generation(multiple),
                prompts.question(choice, labels), prompts.style(choice.style()), evidence);
        Draft draft = drafter.draft(input, remaining);
        if (!multiple && draft.citations().size() != 1) {
            throw new IllegalArgumentException("Invalid single answer");
        }
        return draft;
    }
}

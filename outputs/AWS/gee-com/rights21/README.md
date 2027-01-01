# Rights guide V22

For a patient release, run the rights assembler on the verified patient package after catalogue reconciliation and before final digest and release checks. Use a fresh file for the result.

    python3 outputs/AWS/gee-com/rights21/assemble.py base.html candidate.html

The assembler expects a single unextended base. It keeps the four nonce slots and the story, catalogue and topic pages. The final object uses the 6 MB website switch limit. The original builder still checks the 4 MB base. Verify the current live answer version and confirm the prior PageKey before promotion. Preserve the rights extension when merging a subsequent full release. For a page-only rollback use the previous immutable PageKey only if this revision still owns the stack.

The ordinary /rights visit loads the V22 design with a professional review warning. It searches locally. No questions are sent to the live answer gateway. The optional list has a separate browser storage key. A direct topic, hash or /rights?view=classic request keeps the original guide, as do older browsers without the required decompression and digest APIs. The original home chat is unchanged.

Use the production CSP and the browser test in this folder to check a staged file. The test intercepts requests locally. No patient information is needed.

The rights21 directory, template identifier and saved list key remain stable for compatibility with the monitor and existing saved lists. Require the rendered gee-22 marker before accepting a release.

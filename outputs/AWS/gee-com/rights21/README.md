# Package the local V22 rights guide

[Website build](../../../../README.md#build-and-test-offline) · [Release planner](../deploy/README.md) · [Java tests](TestAssemble.java)

The [guide](guide.html) differs from the [original V22 release](https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/blob/046581d56b412e737573b2be2f996b26c3b0b925/outputs/AWS/gee-com/rights21/guide.html) only in the English landing link’s label. “Know Your Rights” still opens `#home`.

Keep the `rights21` directory, browser storage key and template ID stable across releases. The regular site build produces a base page. Use this additional step only for releases that include the local guide.

## Build offline

From the repository root with JDK 21, Bash and Node.js 24, choose fresh output paths.

```sh
bash outputs/AWS/gee-com/build.sh test
bash outputs/AWS/gee-com/build.sh patient ../base.html
sh outputs/AWS/gee-com/rights21/assemble.sh ../base.html ../gee-com.html
node outputs/AWS/gee-com/fact-checker-test.cjs ../gee-com.html
```

[Assemble.java](Assemble.java) verifies the guide digest, checks that the page and story use one catalogue revision, and compresses the guide with the same Java encoder as the catalogue. It rejects an already extended page and preserves existing output files. Review any changed guide before updating its digest. The original base must fit within 4 MB and the assembled package must stay below 6 MB. The monitor limits the compressed text to 256 KiB and the decoded guide to 512 KiB.

## Verify the candidate

- Confirm a plain `/rights` visit displays the `gee-22` marker. The guide searches locally. Check that the screen cover and exit controls still work.
- Check a topic link, a hash link and `/rights?view=classic`. These keep the classic reader. A failed digest or decompression returns to the classic view.
- Check the home chat, sources and story. Compare the answer revision with the matching gateway and record the **final** page digest after assembly. Preserve the previous immutable page key and its matching gateway revision for rollback.

The launcher writes a local file. It cannot publish the page or contact AWS.

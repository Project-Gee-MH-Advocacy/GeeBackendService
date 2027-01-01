# GeeRpcFormat

[Java agent](../README.md) · [RPC schemas](rpc/v1) · [Java validator](src/main/java/com/projectgee/rpc/v1/RpcFormat.java) · [Contract tests](src/test/java/com/projectgee/rpc/v1/FormatTest.java)

**Private Java 21 library · [1.0.0](rpc/VERSION)**

Use this package to check a decoded message before handing it to another component. It owns the
wire format. The backend authenticates the caller and selects the expected contract. The business
package and the Fact Checker still decide whether evidence supports an answer.

## From input to decision

```mermaid
flowchart TD
    accTitle: Validate one message at a private boundary
    accDescr: The caller selects a v1 schema and rejects malformed input. Accepted messages still need domain checks.
    A["Trusted operation"] --> B["Choose expected v1 schema"]
    C["Size-limited decoded payload"] --> D{"Fields and references valid?"}
    B --> D
    D -->|No| E["Return a fixed error"]
    D -->|Yes| F{"Cross-field rules pass?"}
    F -->|No| E
    F -->|Yes| G["Apply business and evidence checks"]
```

For example, the handler expects a request when it receives a scenario. An otherwise valid response
is the wrong message at that boundary. A well-formed request still needs a supported scenario and
a successful evidence check before the handler can return an answer.

## Run locally

From the repository root with JDK 21, Bash and jq, run

```bash
bash agent/build.sh --rpc-only
```

This builds and tests `agent/build/GeeRpcFormat.jar` offline. It needs no other Gee package.
Expect `GeeRpcFormat passed 538 checks across 20 schemas` and a SHA-256 digest.
Remove the generated JAR after inspection. On a failure, reproduce with a fictional input and report the
schema name and package revision privately to the maintainers. Keep the original payload out of reports.
The JAR contains the validator, the version and the JSON Schema 2020-12 files.
The identifiers under `https://projectgee.com/rpc/v1/` identify bundled schemas. Resolve references
from the same directory. No schemas are fetched over the network.

```java
import com.projectgee.rpc.v1.RpcFormat;
import java.util.Map;

var request = Map.of("version", 1, "scenario", "map");
RpcFormat.require("request", request);
boolean rejected = !RpcFormat.valid("request", Map.of("version", 2, "scenario", "map"));
```

Use `valid` for a boolean or `require` for a fixed, input-free exception. `types()` lists the schema
names. Choose the expected type from the operation or queue. For example, call `require("image", output)`
in an image worker. Use `output` only where all four kinds are allowed. The caller must limit the
body size and reject duplicate JSON keys before decoding into maps and lists. Never log rejected content.

## What the schemas check

- **Entry point** — [asset](rpc/v1/asset.schema.json)
  - **Accepted data** — One record's transfer fields and one typed processor output.
- **Entry point** — [output](rpc/v1/output.schema.json)
  - **Accepted data** — Exactly one of [text](rpc/v1/text.schema.json) including PDF, [image](rpc/v1/image.schema.json), [audio](rpc/v1/audio.schema.json) or [video](rpc/v1/video.schema.json).
- **Entry point** — [turn](rpc/v1/turn.schema.json)
  - **Accepted data** — One speaker label, start, end and text. Audio and video may have no speech.
- **Entry point** — [evidence](rpc/v1/evidence.schema.json)
  - **Accepted data** — A [source reference](rpc/v1/reference.schema.json) with spans or a [provider reference](rpc/v1/provider.schema.json) with a check date and excerpts.
- **Entry point** — [request](rpc/v1/request.schema.json) and [response](rpc/v1/response.schema.json)
  - **Accepted data** — Synthetic DEV scenario and terminal result. Only a ready answer carries text, citations and full coverage.
- **Entry point** — [selection](rpc/v1/selection.schema.json) and [passage](rpc/v1/passage.schema.json)
  - **Accepted data** — Approved topic codes and catalogue edition, or a passage from that edition.
- **Entry point** — [generation](rpc/v1/generation.schema.json) and [draft](rpc/v1/draft.schema.json)
  - **Accepted data** — Instructions, rendered question, style and passages, or ordered candidate segments and citations.
- **Entry point** — [review](rpc/v1/review.schema.json), [audit](rpc/v1/audit.schema.json) and [claim](rpc/v1/claim.schema.json)
  - **Accepted data** — Candidate and cited originals, then an independent review with one row per claim. A well-formed review can reject the draft.
- **Entry point** — [totals](rpc/v1/totals.schema.json)
  - **Accepted data** — Aggregate service deltas. A completion can refer to a start from an earlier batch.

The asset envelope is a projection of an approved record. Copy only these fields. The eight-character
ID identifies the asset, `seq` identifies the revision, and `version` identifies the RPC major version.
Keep the intake job ID, storage version, object paths, grants, binary contents and identities out of this envelope.

```json
{
  "version": 1,
  "id": "A1B2C3D4",
  "seq": 0,
  "created": "2026-12-30",
  "event": "",
  "updated": "2026-12-30 18:15:00 UTC",
  "category": "Personal Account",
  "matters": ["Medical"],
  "output": {
    "kind": "text",
    "pageCount": 1,
    "pageUIDs": [],
    "pages": ["The fictional library has a blue desk."],
    "needsOCR": false,
    "turns": []
  }
}
```

An empty event means the occurrence date is unknown. Processor output may precede the assignment
of final page IDs. Java also checks calendar dates, page counts, blank pages requiring OCR,
30-second offsets, ordered speaker turns within the duration, and consistency of passages and citations.
A valid reference still needs an independent content and source check. File identification, scanning,
decoding, access control and approval remain with the records service.

## Compatibility and changes

Versioned DEV calls use `{"version":1,"scenario":"map"}`. A malformed or unsupported version receives
`{"version":1,"outcome":"unavailable"}`. The existing scenario-only adapter keeps its original
unversioned request and response. The standalone validator always requires the version on requests,
responses, asset envelopes and service totals. Nested payloads use the enclosing v1 contract or
the caller's explicit v1 schema selection.

1. Edit the [schemas](rpc/v1) and add a valid example plus failure cases to the [tests](src/test/java/com/projectgee/rpc/v1/FormatTest.java).
   Every object has an exact field set. Treat a new required field, stricter limit or changed meaning as a breaking change.
2. Update [VERSION](rpc/VERSION). Keep incompatible formats in a new major directory and Java namespace.
   Keep existing readers until their callers migrate. Use a minor release for a new independent type.
3. Run `bash agent/scripts/test-build.sh`. This also checks the tracked [fictional outputs](../../outputs/tests/fictional/results.json)
   and [evidence records](../../outputs/AWS/evidence.json), package isolation, handler compatibility,
   repeatable builds and failed upgrades.

[compile.jq](compile.jq) translates this package's closed JSON Schema vocabulary into Java predicates.
The build rejects unsupported keywords and missing or cyclic references. Add support and tests before
using a new keyword. Keep generated classes and test data out of source control.

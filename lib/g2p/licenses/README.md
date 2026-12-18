# Third-party code and data in lib/g2p

| What | Where it is used | Source | Licence | In git |
| --- | --- | --- | --- | --- |
| misaki `en.py` (stress rules, special cases, `-s` / `-ed` / `-ing` and possessive rules), ported | `MisakiLexicon.kt` | https://github.com/hexgrad/misaki (commit `fba1236595f2d2bf21d414ba6e57d25256afada3`) | Apache-2.0, `misaki-LICENSE` | port only |
| misaki gold dictionaries: readings by part of speech and capitalised entries, extracted to `misaki-us-extra.tsv` / `misaki-gb-extra.tsv` | runtime data | same, `misaki/data/us_gold.json`, `gb_gold.json` | Apache-2.0, `misaki-LICENSE` | no (fetched, 0.32 MB each) |
| Kokoro v1.0 pack: `lexicon-us-en.txt`, `lexicon-gb-en.txt` (misaki's gold and silver dictionaries flattened by sherpa-onnx), `tokens.txt` | runtime data | https://github.com/RetRo99/tts-models/releases/tag/models-kokoro-v1_0-20261011 (from https://huggingface.co/csukuangfj/kokoro-multi-lang-v1_0) | Apache-2.0, `kokoro-pack-LICENSE` | no (already in the pack) |
| CMUdict `cmudict.dict` | runtime data | https://github.com/cmusphinx/cmudict (commit `74790861f652b15e4ac49015a90074ad62a27690`) | BSD-2-Clause, `cmudict-LICENSE` | no (fetched, 3.6 MB) |
| g2p_en 2.1.0 model weights `checkpoint20.npz`, converted to `g2p_en.bin`; its inference code, ported | `G2pEnModel.kt`, runtime data | https://github.com/Kyubyong/g2p, https://pypi.org/project/g2p-en/2.1.0/ | Apache-2.0, `g2p_en-LICENSE` | port only; weights fetched (3.3 MB) |

`tools/g2p/fetch_data.py` downloads and converts the data (checksums pinned) into
`~/.cache/parrot-g2p/v1`; the build runs it before this module's tests.

Used only to record the golden test lists (`tools/g2p/record_golden.py`, in a venv that is
not committed), never shipped: misaki 0.9.4 (Apache-2.0), spaCy 3.7.5 and en_core_web_sm
(MIT), num2words 0.5.6 (LGPL-2.1: run as a tool, no code taken from it), numpy (BSD).
misaki's BART fallback model and espeak-ng (GPL-3.0) are not used.

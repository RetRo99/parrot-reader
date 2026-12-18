Recorded once by `tools/g2p/record_golden.py`:

- `golden-us.tsv`: output of misaki 0.9.4 (https://github.com/hexgrad/misaki, Apache-2.0,
  `lib/g2p/licenses/misaki-LICENSE`), American, no fallback, for `tools/g2p/golden_words.txt`
  and `golden_sentences.txt`.
- `g2p-en-golden.tsv`: phones from the g2p_en 2.1.0 model (https://github.com/Kyubyong/g2p,
  Apache-2.0, `lib/g2p/licenses/g2p_en-LICENSE`), computed with its own numpy maths.

- `sl-golden.tsv`: 200 public-domain sentences (sl.wikisource.org) with what our own Slovenian rules
  (`SlovenianG2p`) give for them, pinned by `SlovenianG2pTest`. It is our output, not espeak's; regenerate it with
  `SlovenianG2pDumpTest` (see `tools/sl-artur/espeak_compare.py`) only when a rule change is meant.

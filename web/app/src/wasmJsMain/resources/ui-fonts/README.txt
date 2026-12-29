Main.kt preloads these fonts for glyphs Figtree lacks, including pronunciations,
names and descriptions in the offline dictionary. Characters outside the bundled
coverage (for example, in a book title) can still appear as boxes. NoFontDownloads.kt
keeps Compose from requesting fonts from Google.

Preload order and source faces (all SIL Open Font License 1.1, see OFL.txt):
  ParrotFallbackSans.ttf      Noto Sans 2.015, regular, including basic Cyrillic and the Greek of the interface
  ParrotFallbackSymbols.ttf   Noto Sans Symbols 2 2.008
  ParrotFallbackCJK.ttf       Noto Sans SC 2.004, regular
  ParrotFallbackArabic.ttf    Noto Sans Arabic 2.013, regular
  ParrotFallbackMath.ttf      Noto Sans Math 3.000
  ParrotFallbackEmoji.ttf     Noto Emoji 3.002, regular, monochrome

Each subset supplies characters absent from earlier faces. HarfBuzz keeps the glyphs
needed for shaping them, including Arabic joining forms. All have Figtree's line
metrics. Skiko picks a fallback by character, so bold fallback text uses synthetic bold.

Rebuild from the repository root after one web build. Requires HarfBuzz 14.6.0,
Fontconfig's fc-query, curl, Node and Python 3.

  D=web/app/src/wasmJsMain/resources/ui-fonts
  S=$(mktemp -d)
  N=https://raw.githubusercontent.com/notofonts/notofonts.github.io/7a35fe3411ec512a8a0ed9f9e7ace74a24ea3444/fonts
  G=https://raw.githubusercontent.com/google/fonts/3be84ecb1cb6f259e6766badc72d86fcb28f5232/ofl
  for family in NotoSansSymbols2 NotoSansArabic NotoSansMath; do
      curl -fsSL "$N/$family/unhinted/ttf/$family-Regular.ttf" -o "$S/$family.ttf"
  done
  curl -fsSL "$G/notosanssc/NotoSansSC%5Bwght%5D.ttf" -o "$S/NotoSansSC.ttf"
  curl -fsSL "$G/notoemoji/NotoEmoji%5Bwght%5D.ttf" -o "$S/NotoEmoji.ttf"

  U=$(node web/tools/font-coverage-check.mjs --needed),0400-045F,0490-0491
  covered=""
  subset() {
      local output="$D/ParrotFallback$1.ttf" source="$2"
      shift 2
      hb-subset "$source" --unicodes="$U" --unicodes-="$covered" "$@" -o "$output" || return 1
      covered="$covered $(fc-query -f '%{charset}' "$output")"
  }
  subset Sans feature/reader/ui/src/androidMain/assets/reader-fonts/bundled/NotoSans.ttf --instance=wght=400,wdth=100
  subset Symbols "$S/NotoSansSymbols2.ttf"
  subset CJK "$S/NotoSansSC.ttf" --instance=wght=400
  subset Arabic "$S/NotoSansArabic.ttf"
  subset Math "$S/NotoSansMath.ttf"
  subset Emoji "$S/NotoEmoji.ttf" --instance=wght=400
  python3 web/tools/font-metrics.py base-ui/src/commonMain/composeResources/font/figtree_regular.ttf "$D"/*.ttf
  node web/tools/font-coverage-check.mjs

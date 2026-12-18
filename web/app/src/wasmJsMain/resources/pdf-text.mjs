// A PDF page's text as pdf.js gives it (getTextContent items), shaped like the text pdfbox-android and PDFKit give the phones' book card:
// one line per line of the page, a blank line where the page leaves a gap (a new block), so the shared reading of a PDF's first lines
// (lib books-domain excerptFromPdfPages) tells headings, running lines and paragraphs apart the same way on every platform.
export function pageText(items) {
    let out = "", lineY = null, ended = false;
    for (const item of items) {
        const y = item.transform ? item.transform[5] : null;
        if (item.str) {
            // A gap of well over a line's height above this line is a new block.
            if (ended && lineY !== null && y !== null && lineY - y > 1.6 * (item.height || 12)) out += "\n";
            out += item.str;
            ended = false;
            lineY = y;
        }
        if (item.hasEOL && !ended && out && !out.endsWith("\n")) {
            out += "\n";
            ended = true;
        }
    }
    return out;
}

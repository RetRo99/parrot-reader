// The name this browser gives itself in Parrot Cloud ("Where do you want to continue?"), as
// the phones give their model: "<browser> on <system>", e.g. "Brave on macOS". No versions.
// Self-check: node web/tools/device-name-check.mjs

const BRANDS = [["Brave", "Brave"], ["Microsoft Edge", "Edge"], ["Opera", "Opera"], ["Vivaldi", "Vivaldi"], ["Google Chrome", "Chrome"]];
// Order matters: Edge, Opera and Chrome on iOS all say "Safari"; Chromium browsers say "Chrome".
const AGENTS = [[/Edg(e|A|iOS)?\//, "Edge"], [/OPR\/|Opera/, "Opera"], [/Vivaldi\//, "Vivaldi"], [/SamsungBrowser\//, "Samsung Internet"],
    [/Firefox\/|FxiOS\//, "Firefox"], [/Chrome\/|CriOS\//, "Chrome"], [/Safari\//, "Safari"]];
const SYSTEMS = [[/iPhone|iPod/, "iOS"], [/iPad/, "iPadOS"], [/Android/, "Android"], [/CrOS/, "ChromeOS"], [/Windows/, "Windows"],
    [/Mac OS X|Macintosh/, "macOS"], [/Linux/, "Linux"]];

// `brands` and `platform` are navigator.userAgentData's (absent in Firefox and Safari); `brave`
// is whether navigator.brave exists (Brave says "Chrome" in its user agent).
export function deviceName(userAgent, brands, platform, brave) {
    const ua = userAgent || "";
    const names = (brands || []).map((brand) => brand.brand);
    const browser = (brave && "Brave")
        || BRANDS.find(([brand]) => names.includes(brand))?.[1]
        || AGENTS.find(([pattern]) => pattern.test(ua))?.[1];
    const system = (platform && platform !== "Unknown" ? platform.replace(/^Chrome OS$/, "ChromeOS") : null)
        || SYSTEMS.find(([pattern]) => pattern.test(ua))?.[1];
    if (browser && system) return browser + " on " + system;
    return browser || system || "Browser";
}

globalThis.parrotDeviceName = () => {
    const data = navigator.userAgentData;
    return deviceName(navigator.userAgent, data?.brands, data?.platform, !!navigator.brave);
};

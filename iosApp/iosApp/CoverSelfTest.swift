#if DEBUG
import Foundation
import ImageIO
import ReadiumShared
import ReadiumStreamer

/// Launch with `-ParrotCoverSelfTest <epub path>`: runs the bridge's cover extraction, logs size, bytes and memory.
enum CoverSelfTest {
    static func runIfRequested() {
        let args = ProcessInfo.processInfo.arguments
        guard let i = args.firstIndex(of: "-ParrotCoverSelfTest"), i + 1 < args.count else { return }
        let path = args[i + 1]
        Task.detached {
            let before = footprintMB()
            let client = DefaultHTTPClient()
            let retriever = AssetRetriever(httpClient: client)
            let opener = PublicationOpener(
                parser: DefaultPublicationParser(httpClient: client, assetRetriever: retriever, pdfFactory: DefaultPDFDocumentFactory()),
                contentProtections: []
            )
            guard let url = FileURL(url: URL(fileURLWithPath: path)),
                  case .success(let asset) = await retriever.retrieve(url: url),
                  case .success(let pub) = await opener.open(asset: asset, allowUserInteraction: false) else {
                NSLog("COVERTEST %@ open failed", path); return
            }
            let out = await ReadiumEpubMetadataBridge.extractCover(publication: pub)
            let after = footprintMB()
            guard let out, let data = FileManager.default.contents(atPath: out),
                  let src = CGImageSourceCreateWithData(data as CFData, nil),
                  let p = CGImageSourceCopyPropertiesAtIndex(src, 0, nil) as? [CFString: Any] else {
                NSLog("COVERTEST %@ no cover, footprint %.0f -> %.0f MB", (path as NSString).lastPathComponent, before, after); return
            }
            NSLog("COVERTEST %@ stored %@x%@ bytes=%d footprint %.0f -> %.0f MB", (path as NSString).lastPathComponent,
                  "\(p[kCGImagePropertyPixelWidth]!)", "\(p[kCGImagePropertyPixelHeight]!)", data.count, before, after)
        }
    }

    private static func footprintMB() -> Double {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<natural_t>.size)
        let r = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) { task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count) }
        }
        return r == KERN_SUCCESS ? Double(info.phys_footprint) / 1_048_576 : -1
    }
}
#endif

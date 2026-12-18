import Foundation
import AVFoundation
import ImageIO
import UniformTypeIdentifiers
import ComposeApp
import ReadiumShared
import ReadiumStreamer

/// Swift implementation of the EPUB metadata extraction bridge.
/// Uses Readium's PublicationOpener to extract title, author, description,
/// cover image, and media overlay detection from EPUB files.
class ReadiumEpubMetadataBridge: EpubMetadataBridge {

    private lazy var httpClient: HTTPClient = DefaultHTTPClient()
    private lazy var assetRetriever = AssetRetriever(httpClient: httpClient)
    private lazy var publicationOpener = PublicationOpener(
        parser: DefaultPublicationParser(
            httpClient: httpClient,
            assetRetriever: assetRetriever,
            pdfFactory: DefaultPDFDocumentFactory()
        ),
        contentProtections: []
    )

    func extractMetadata(
        filePath: String,
        callback: @escaping (EpubMetadataResult?) -> Void
    ) {
        Task.detached { [weak self] in
            guard let self = self else {
                callback(nil)
                return
            }

            do {
                let foundationUrl = URL(fileURLWithPath: filePath)
                guard let fileUrl = FileURL(url: foundationUrl) else {
                    callback(nil)
                    return
                }

                let assetResult = await self.assetRetriever.retrieve(url: fileUrl)
                guard case .success(let asset) = assetResult else {
                    callback(nil)
                    return
                }

                let publicationResult = await self.publicationOpener.open(
                    asset: asset,
                    allowUserInteraction: false
                )

                guard case .success(let publication) = publicationResult else {
                    callback(nil)
                    return
                }

                let metadata = publication.metadata

                let title = metadata.title ?? ""
                let author = metadata.authors.first?.name
                let description = metadata.description

                let publicationDate: String? = {
                    if let date = metadata.published {
                        return date.description
                    }
                    return nil
                }()

                let hasMediaOverlays = Self.detectMediaOverlays(publication: publication)

                let coverFilePath = await Self.extractCover(publication: publication)

                callback(EpubMetadataResult(
                    title: title,
                    author: author,
                    description: description,
                    coverFilePath: coverFilePath,
                    hasMediaOverlays: hasMediaOverlays,
                    publicationDate: publicationDate,
                    identifier: metadata.identifier
                ))
            } catch {
                callback(nil)
            }
        }
    }

    /// Longest side a stored cover keeps; the same cap as Android's COVER_MAX_SIDE_PX.
    static let coverMaxSidePx = 2048

    /// Writes the cover as a PNG whose long side is at most `coverMaxSidePx`, or returns nil.
    /// The raw bytes go to ImageIO, so a huge picture (8000x8000) is never decoded whole.
    static func extractCover(publication: Publication) async -> String? {
        // Like Readium's cover(): the first cover-rel link that decodes (an EPUB may list an HTML cover page first).
        var png: Data?
        for link in publication.linksWithRel(.cover) {
            if let data = try? await publication.get(link)?.read().get(), let p = downsampledPng(data) { png = p; break }
        }
        // PDFs have no cover-rel link: Readium renders page 1 (page-sized, so decoding it whole is fine).
        if png == nil, let image = try? await publication.cover().get(), let data = image.pngData() { png = downsampledPng(data) }
        guard let png else { return nil }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("cover_\(UUID().uuidString).png")
        guard (try? png.write(to: url)) != nil else { return nil }
        return url.path
    }

    static func downsampledPng(_ data: Data, maxSidePx: Int = coverMaxSidePx) -> Data? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let w = props[kCGImagePropertyPixelWidth] as? Int,
              let h = props[kCGImagePropertyPixelHeight] as? Int else { return nil }
        let options: [CFString: Any] = [
            // min(): a cover under the cap keeps its size instead of being scaled up.
            kCGImageSourceThumbnailMaxPixelSize: min(maxSidePx, max(w, h)),
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        let out = NSMutableData()
        guard let dest = CGImageDestinationCreateWithData(out, UTType.png.identifier as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(dest, image, nil)
        return CGImageDestinationFinalize(dest) ? out as Data : nil
    }

    // The one narration rule for all three platforms (lib/epub isNarratedEpub): the type syncs.
    static func detectMediaOverlays(publication: Publication) -> Bool {
        EpubNarrationKt.isNarratedEpub(
            durationSeconds: publication.metadata.duration.map { KotlinDouble(value: $0) },
            resourceMediaTypes: publication.resources.map { $0.mediaType?.string ?? "" },
            resourceHrefs: publication.resources.map { $0.href.description }
        )
    }
}

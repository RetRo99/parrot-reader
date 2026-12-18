/// One pass through an audio file in the SMIL sequence, measured on the file's original clock.
struct NarrationFileVisit<File: Equatable> {
    let file: File
    let clipIndices: [Int]
    let startMs: Int64
    let endMs: Int64?

    func contains(_ fileMs: Int64) -> Bool {
        fileMs >= startMs && endMs.map { fileMs < $0 } != false
    }

    func clampedPosition(_ fileMs: Int64) -> Int64 {
        max(startMs, min(fileMs, endMs ?? fileMs))
    }

    func ended(fileMs: Int64, itemEnded: Bool) -> Bool {
        itemEnded || endMs.map { fileMs >= $0 } == true
    }
}

func narrationFileVisits<File: Equatable>(
    _ clips: [(file: File, startMs: Int64, endMs: Int64?)]
) -> [NarrationFileVisit<File>] {
    var groups: [[Int]] = []
    for index in clips.indices {
        if index > 0, clips[index - 1].file == clips[index].file {
            groups[groups.count - 1].append(index)
        } else {
            groups.append([index])
        }
    }
    return groups.map { indices in
        let ordered = indices.sorted { clips[$0].startMs < clips[$1].startMs }
        let first = clips[ordered[0]]
        let last = clips[ordered[ordered.count - 1]]
        let end = last.endMs.flatMap { _ in indices.compactMap { clips[$0].endMs }.max() }
        return NarrationFileVisit(file: first.file, clipIndices: ordered, startMs: first.startMs, endMs: end)
    }
}

func narrationVisitIndex<File: Equatable>(
    _ visits: [NarrationFileVisit<File>], file: File, fileMs: Int64?, preferred: Int?
) -> Int? {
    let candidates = visits.indices.filter { visits[$0].file == file }
    let preferred = preferred.flatMap { candidates.contains($0) ? $0 : nil }
    if let fileMs {
        if let preferred, visits[preferred].endMs != nil, visits[preferred].contains(fileMs) { return preferred }
        if let matching = candidates.first(where: { visits[$0].endMs != nil && visits[$0].contains(fileMs) }) {
            return matching
        }
        if let preferred, visits[preferred].contains(fileMs) { return preferred }
        if let matching = candidates.first(where: { visits[$0].contains(fileMs) }) { return matching }
        if let ending = candidates.first(where: { visits[$0].endMs == fileMs }) { return ending }
        if preferred == nil, let last = candidates.filter({ visits[$0].startMs <= fileMs })
            .max(by: { visits[$0].startMs < visits[$1].startMs }) {
            return last
        }
    }
    return preferred ?? candidates.first
}

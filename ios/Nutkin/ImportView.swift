import Compression
import NutkinCore
import SwiftUI
import UniformTypeIdentifiers

/// Importer ses enregistrés depuis les fichiers d'export officiels.
struct ImportView: View {
    @Environment(Store.self) private var store
    @Environment(Pro.self) private var pro
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var picking = false
    @State private var working = false
    @State private var progress = 0
    @State private var total = 0
    @State private var result: String?

    private let sources: [(String, String, String)] = [
        ("TikTok", "https://www.tiktok.com/setting/download-your-data", "JSON"),
        ("Instagram", "https://accountscenter.instagram.com/info_and_permissions/dyi/", "JSON"),
        ("YouTube", "https://takeout.google.com/settings/takeout/custom/youtube", "playlists"),
        ("Pinterest", "https://www.pinterest.com/settings/privacy", "data"),
    ]

    var body: some View { screenBody.tracked("import") }

    @ViewBuilder private var screenBody: some View {
        NavigationStack {
            List {
                Section(tr("1 · Demande tes fichiers", "1 · Request your files")) {
                    ForEach(sources, id: \.0) { s in
                        Button { if let u = URL(string: s.1) { openURL(u) } } label: {
                            LabeledContent(s.0) { Image(systemName: "arrow.up.right.square") }
                        }
                    }
                }
                Section {
                    if working {
                        ProgressView(value: Double(progress), total: Double(max(total, 1))) { Text("\(progress) / \(total)") }
                    } else {
                        Button(tr("Choisir mes fichiers", "Pick my files"), systemImage: "folder") { picking = true }
                    }
                    if let result { Text(result).font(.subheadline) }
                } header: {
                    Text(tr("2 · Donne-les à Nutkin", "2 · Give them to Nutkin"))
                } footer: {
                    Text(tr("Le .zip reçu par mail, tel quel. Seuls tes favoris et enregistrés sont lus. Les 100 plus récents sont offerts.",
                            "The .zip you got by email, as is. Only favourites and saved posts are read. Your 100 most recent are free."))
                }
            }
            .navigationTitle(tr("Importer", "Import"))
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(role: .close) { dismiss() } } }
            .fileImporter(isPresented: $picking, allowedContentTypes: [.zip, .json, .commaSeparatedText, .html, .plainText], allowsMultipleSelection: true) { r in
                if case .success(let urls) = r { Task { await run(urls) } }
            }
            .interactiveDismissDisabled(working)
        }
    }

    private func run(_ urls: [URL]) async {
        working = true
        result = nil
        var items: [ImportParser.Item] = []
        for url in urls {
            let access = url.startAccessingSecurityScopedResource()
            defer { if access { url.stopAccessingSecurityScopedResource() } }
            guard let data = try? Data(contentsOf: url) else { continue }
            if url.pathExtension.lowercased() == "zip" { items += Zip.items(data, inflate: inflate) }
            else { items += ImportParser.parse(name: url.lastPathComponent, data: data) }
        }
        items = ImportParser.dedup(items)
        total = pro.isPro ? items.count : min(items.count, 100)
        progress = 0
        let added = await store.importItems(items, pro: pro.isPro) { progress = $0 }
        result = items.isEmpty
            ? tr("Aucun enregistré trouvé dans ces fichiers.", "No saved posts found in these files.")
            : tr("\(added) trouvailles rangées 🎉", "\(added) finds sorted 🎉")
        working = false
    }

    private func inflate(_ data: Data, _ size: Int) -> Data? {
        guard size > 0 else { return Data() }
        var out = Data(count: size)
        let written = out.withUnsafeMutableBytes { dst in
            data.withUnsafeBytes { src in
                compression_decode_buffer(dst.bindMemory(to: UInt8.self).baseAddress!, size,
                                          src.bindMemory(to: UInt8.self).baseAddress!, data.count, nil, COMPRESSION_ZLIB)
            }
        }
        return written > 0 ? out.prefix(written) : nil
    }
}

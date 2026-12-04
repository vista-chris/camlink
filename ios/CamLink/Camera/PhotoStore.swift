import Foundation
import UIKit
import Photos
import ImageIO
import UniformTypeIdentifiers
import Combine

struct GalleryPhoto: Codable, Equatable, Identifiable {
    let id: String
    let fileName: String
    let thumbnailFileName: String
    let width: Int
    let height: Int
    let byteCount: Int
    let createdAt: Date
    let lensName: String
    let isHDR: Bool
    var savedToLibrary: Bool

    var resolutionLabel: String { "\(width)×\(height)" }
}

struct PhotoSaveOutcome {
    let photo: GalleryPhoto
    let savedToLibrary: Bool
}

enum PhotoStoreError: LocalizedError {
    case storageUnavailable
    case encodingFailed
    case writeFailed(String)

    var errorDescription: String? {
        switch self {
        case .storageUnavailable:
            return "The app's photo storage is unavailable."
        case .encodingFailed:
            return "The photograph could not be encoded."
        case .writeFailed(let message):
            return "The photograph could not be saved: \(message)"
        }
    }
}

/// App-local capture gallery. Every photo is written to Application Support
/// immediately; saving to the system photo library is a separate, optional
/// step. Streaming is never paused for a still capture.
@MainActor
final class PhotoStore: ObservableObject {
    @Published private(set) var photos: [GalleryPhoto] = []
    @Published private(set) var libraryStatus: PHAuthorizationStatus
    @Published private(set) var isSaving: Bool = false
    @Published private(set) var lastError: String?

    private let fileManager = FileManager.default
    private let ioQueue = DispatchQueue(label: "studio.camlink.photo-store", qos: .utility)
    private let directory: URL
    private let metadataURL: URL

    init() {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        directory = support.appendingPathComponent("CamLink/Photos", isDirectory: true)
        metadataURL = directory.appendingPathComponent("photos.json")
        libraryStatus = PHPhotoLibrary.authorizationStatus(for: .addOnly)
        try? fileManager.createDirectory(at: directory, withIntermediateDirectories: true)
        load()
    }

    var totalBytes: Int {
        photos.reduce(0) { $0 + $1.byteCount }
    }

    var totalBytesLabel: String {
        ByteCountFormatter.string(fromByteCount: Int64(totalBytes), countStyle: .file)
    }

    var latestPhoto: GalleryPhoto? { photos.first }

    func imageURL(for photo: GalleryPhoto) -> URL {
        directory.appendingPathComponent(photo.fileName)
    }

    func thumbnailURL(for photo: GalleryPhoto) -> URL {
        directory.appendingPathComponent(photo.thumbnailFileName)
    }

    func shareItems(for photo: GalleryPhoto) -> [Any] {
        let url = imageURL(for: photo)
        return fileManager.fileExists(atPath: url.path) ? [url] : []
    }

    func save(_ capture: CapturedPhotoData, saveToLibrary: Bool) async throws -> PhotoSaveOutcome {
        isSaving = true
        defer { isSaving = false }

        let stored = try await write(capture)
        let shouldSaveToLibrary = saveToLibrary
        var savedToLibrary = false
        if shouldSaveToLibrary {
            savedToLibrary = await writeToPhotoLibrary(capture.data, filename: stored.fileName, createdAt: capture.createdAt)
        }
        await refreshLibraryStatus()

        let photo = GalleryPhoto(
            id: stored.id,
            fileName: stored.fileName,
            thumbnailFileName: stored.thumbnailFileName,
            width: stored.width,
            height: stored.height,
            byteCount: stored.byteCount,
            createdAt: capture.createdAt,
            lensName: capture.lensName,
            isHDR: capture.isHDR,
            savedToLibrary: savedToLibrary
        )
        photos.insert(photo, at: 0)
        persistMetadata()
        lastError = nil
        return PhotoSaveOutcome(photo: photo, savedToLibrary: savedToLibrary)
    }

    func delete(_ photo: GalleryPhoto) {
        try? fileManager.removeItem(at: imageURL(for: photo))
        if photo.thumbnailFileName != photo.fileName {
            try? fileManager.removeItem(at: thumbnailURL(for: photo))
        }
        photos.removeAll { $0.id == photo.id }
        persistMetadata()
    }

    func clear() {
        for photo in photos {
            try? fileManager.removeItem(at: imageURL(for: photo))
            if photo.thumbnailFileName != photo.fileName {
                try? fileManager.removeItem(at: thumbnailURL(for: photo))
            }
        }
        photos = []
        persistMetadata()
    }

    func refreshLibraryStatus() async {
        let status = PHPhotoLibrary.authorizationStatus(for: .addOnly)
        if status == .notDetermined {
            let granted = await withCheckedContinuation { (continuation: CheckedContinuation<Bool, Never>) in
                PHPhotoLibrary.requestAuthorization(for: .addOnly) { result in
                    continuation.resume(returning: result == .authorized || result == .limited)
                }
            }
            _ = granted
        }
        libraryStatus = PHPhotoLibrary.authorizationStatus(for: .addOnly)
    }

    func requestLibraryAccess() async -> Bool {
        await refreshLibraryStatus()
        return libraryStatus == .authorized || libraryStatus == .limited
    }

    // MARK: - Storage

    private struct StoredCapture {
        let id: String
        let fileName: String
        let thumbnailFileName: String
        let width: Int
        let height: Int
        let byteCount: Int
    }

    private func write(_ capture: CapturedPhotoData) async throws -> StoredCapture {
        try await withCheckedThrowingContinuation { continuation in
            ioQueue.async {
                do {
                    guard let source = CGImageSourceCreateWithData(capture.data as CFData, nil) else {
                        throw PhotoStoreError.encodingFailed
                    }
                    let typeIdentifier = (CGImageSourceGetType(source) as String?) ?? UTType.jpeg.identifier
                    let ext: String
                    switch typeIdentifier {
                    case UTType.heic.identifier: ext = "heic"
                    case UTType.png.identifier: ext = "png"
                    case UTType.tiff.identifier: ext = "tiff"
                    default: ext = "jpg"
                    }
                    let id = UUID().uuidString
                    let fileName = "capture-\(id).\(ext)"
                    let photoURL = self.directory.appendingPathComponent(fileName)

                    try capture.data.write(to: photoURL, options: .atomic)
                    try? FileManager.default.setAttributes(
                        [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication],
                        ofItemAtPath: photoURL.path
                    )

                    var width = capture.pixelWidth
                    var height = capture.pixelHeight
                    if let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any] {
                        if width == 0, let value = properties[kCGImagePropertyPixelWidth] as? Int { width = value }
                        if height == 0, let value = properties[kCGImagePropertyPixelHeight] as? Int { height = value }
                    }
                    if width == 0 || height == 0 {
                        if let image = UIImage(data: capture.data) {
                            width = Int(image.size.width * image.scale)
                            height = Int(image.size.height * image.scale)
                        }
                    }

                    let thumbnailName = "thumb-\(id).jpg"
                    let thumbnailURL = self.directory.appendingPathComponent(thumbnailName)
                    if let thumbnail = Self.makeThumbnail(source: source) {
                        try Self.writeThumbnail(thumbnail, to: thumbnailURL)
                    } else {
                        // Extremely rare fallback: keep the original usable by
                        // the gallery. The view loads it at its native size.
                        try FileManager.default.copyItem(at: photoURL, to: thumbnailURL)
                    }

                    let attributes = try? FileManager.default.attributesOfItem(atPath: photoURL.path)
                    let bytes = (attributes?[.size] as? NSNumber)?.intValue ?? capture.data.count

                    continuation.resume(returning: StoredCapture(
                        id: id,
                        fileName: fileName,
                        thumbnailFileName: thumbnailName,
                        width: width,
                        height: height,
                        byteCount: bytes
                    ))
                } catch {
                    continuation.resume(throwing: error)
                }
            }
        }
    }

    private nonisolated static func makeThumbnail(source: CGImageSource) -> CGImage? {
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: 900,
            kCGImageSourceShouldCacheImmediately: true,
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }

    private nonisolated static func writeThumbnail(_ image: CGImage, to url: URL) throws {
        guard let destination = CGImageDestinationCreateWithURL(
            url as CFURL,
            UTType.jpeg.identifier as CFString,
            1,
            nil
        ) else {
            throw PhotoStoreError.encodingFailed
        }
        let options: [CFString: Any] = [kCGImageDestinationLossyCompressionQuality: 0.82]
        CGImageDestinationAddImage(destination, image, options as CFDictionary)
        guard CGImageDestinationFinalize(destination) else {
            throw PhotoStoreError.encodingFailed
        }
    }

    private func writeToPhotoLibrary(_ data: Data, filename: String, createdAt: Date) async -> Bool {
        var status = PHPhotoLibrary.authorizationStatus(for: .addOnly)
        if status == .notDetermined {
            status = await withCheckedContinuation { (continuation: CheckedContinuation<PHAuthorizationStatus, Never>) in
                PHPhotoLibrary.requestAuthorization(for: .addOnly) { result in
                    continuation.resume(returning: result)
                }
            }
        }
        libraryStatus = status
        guard status == .authorized || status == .limited else { return false }

        do {
            try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
                PHPhotoLibrary.shared().performChanges {
                    let request = PHAssetCreationRequest.forAsset()
                    let options = PHAssetResourceCreationOptions()
                    options.originalFilename = filename
                    request.addResource(with: .photo, data: data, options: options)
                } completionHandler: { success, error in
                    if success {
                        continuation.resume()
                    } else {
                        continuation.resume(throwing: error ?? PhotoStoreError.writeFailed("The photo library rejected the capture."))
                    }
                }
            }
            return true
        } catch {
            lastError = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription
            return false
        }
    }

    // MARK: - Metadata

    private func load() {
        guard let data = try? Data(contentsOf: metadataURL),
              let decoded = try? JSONDecoder().decode([GalleryPhoto].self, from: data) else {
            photos = []
            return
        }
        photos = decoded
            .filter { fileManager.fileExists(atPath: imageURL(for: $0).path) }
            .sorted { $0.createdAt > $1.createdAt }
    }

    private func persistMetadata() {
        guard let data = try? JSONEncoder().encode(photos) else { return }
        try? data.write(to: metadataURL, options: .atomic)
    }
}

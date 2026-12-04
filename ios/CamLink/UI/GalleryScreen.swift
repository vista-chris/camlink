import SwiftUI
import UIKit

struct GalleryScreen: View {
    @EnvironmentObject private var app: AppState
    @State private var selectedPhoto: GalleryPhoto?
    @State private var showClearConfirm = false

    private let columns = [GridItem(.adaptive(minimum: 150), spacing: 10)]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                PSPageHeader(
                    eyebrow: "Captures",
                    title: "Gallery",
                    subtitle: "Still photographs are captured at the highest resolution the active format supports, without interrupting the live stream."
                ) {
                    PSButton(title: "Clear", systemImage: "trash", kind: .secondary, isDisabled: app.photoStore.photos.isEmpty) {
                        showClearConfirm = true
                    }
                }

                LazyVGrid(columns: [GridItem(.adaptive(minimum: 230), spacing: 10)], spacing: 10) {
                    PSStatTile(label: "Captures", value: "\(app.photoStore.photos.count)")
                    PSStatTile(label: "Local storage", value: app.photoStore.totalBytesLabel)
                    PSStatTile(label: "Quality", value: "Highest available")
                    PSStatTile(label: "Stream impact", value: "None", valueColor: PSTheme.success)
                }

                if app.photoStore.libraryStatus == .denied || app.photoStore.libraryStatus == .restricted {
                    PSBanner(
                        title: "Photos access is off",
                        message: "Captures are still stored inside CamLink. Grant add-only access to also save them to your photo library.",
                        tone: .warning,
                        icon: "photo.badge.exclamationmark",
                        actionTitle: "Open Settings",
                        action: { app.openSystemSettings() }
                    )
                } else if app.photoStore.libraryStatus == .notDetermined && app.settings.saveToPhotos {
                    PSBanner(
                        title: "Save captures to Photos",
                        message: "CamLink asks for add-only access on the first capture.",
                        tone: .accent,
                        icon: "photo.on.rectangle",
                        actionTitle: "Allow now",
                        action: { Task { await app.requestPhotoLibraryAccess() } }
                    )
                }

                if app.photoStore.photos.isEmpty {
                    PSCard {
                        PSEmptyState(
                            icon: "camera.viewfinder",
                            title: "No captures yet",
                            message: "Use the shutter in the camera viewfinder. Stills use the photo output at full sensor resolution, even while broadcasting.",
                            actionTitle: "Open camera",
                            action: { app.selectedTab = .camera }
                        )
                    }
                } else {
                    LazyVGrid(columns: columns, spacing: 10) {
                        ForEach(app.photoStore.photos) { photo in
                            Button {
                                selectedPhoto = photo
                            } label: {
                                PhotoGridCell(photo: photo)
                            }
                            .buttonStyle(PSPressableStyle())
                            .contextMenu {
                                if let url = URL(string: app.photoStore.imageURL(for: photo).absoluteString) {
                                    ShareLink(item: url) {
                                        Label("Share", systemImage: "square.and.arrow.up")
                                    }
                                }
                                Button(role: .destructive) {
                                    app.photoStore.delete(photo)
                                } label: {
                                    Label("Delete", systemImage: "trash")
                                }
                            }
                        }
                    }
                }

                PSCard {
                    VStack(alignment: .leading, spacing: 8) {
                        PSEyebrow(text: "Photo pipeline")
                        Text("AVCapturePhotoOutput is independent of the WebRTC video track. The photo output is configured with the active format's highest supported dimensions; some devices momentarily reduce video quality during a full-resolution still.")
                            .font(.system(size: 11))
                            .foregroundStyle(PSTheme.textSecondary)
                            .fixedSize(horizontal: false, vertical: true)
                        Text("Photos are stored in Application Support and optionally copied to the system photo library. Deleting here does not delete an asset already saved to Photos.")
                            .font(.system(size: 10))
                            .foregroundStyle(PSTheme.textTertiary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
            .frame(maxWidth: 1120, alignment: .leading)
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .center)
        }
        .background(PSTheme.background)
        .task { await app.photoStore.refreshLibraryStatus() }
        .sheet(item: $selectedPhoto) { photo in
            PhotoDetailSheet(photo: photo)
                .environmentObject(app)
        }
        .confirmationDialog("Delete every in-app capture?", isPresented: $showClearConfirm, titleVisibility: .visible) {
            Button("Delete all captures", role: .destructive) {
                app.clearGallery()
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("This removes local files and metadata. Photos already saved to the system library are not affected.")
        }
    }
}

private struct PhotoGridCell: View {
    @EnvironmentObject private var app: AppState
    let photo: GalleryPhoto

    var body: some View {
        GeometryReader { geometry in
            ZStack(alignment: .bottomLeading) {
                if let image = UIImage(contentsOfFile: app.photoStore.thumbnailURL(for: photo).path) {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                        .frame(width: geometry.size.width, height: geometry.size.height)
                        .clipped()
                } else {
                    PSTheme.surfaceHighlight
                }
                LinearGradient(
                    colors: [.clear, .black.opacity(0.75)],
                    startPoint: .center,
                    endPoint: .bottom
                )
                HStack(alignment: .bottom) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(photo.resolutionLabel)
                            .font(.psMono(10, weight: .semibold))
                            .foregroundStyle(.white)
                        Text(PSFormat.relative(photo.createdAt))
                            .font(.system(size: 9))
                            .foregroundStyle(.white.opacity(0.7))
                    }
                    Spacer()
                    if photo.savedToLibrary {
                        Image(systemName: "checkmark.circle.fill")
                            .font(.system(size: 11))
                            .foregroundStyle(PSTheme.success)
                    } else {
                        Image(systemName: "iphone")
                            .font(.system(size: 10))
                            .foregroundStyle(.white.opacity(0.7))
                    }
                }
                .padding(10)
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(PSTheme.stroke, lineWidth: 1)
        )
    }
}

private struct PhotoDetailSheet: View {
    @EnvironmentObject private var app: AppState
    @Environment(\.dismiss) private var dismiss
    let photo: GalleryPhoto

    @State private var shareItems: [Any] = []
    @State private var showShare = false
    @State private var showDeleteConfirm = false

    var body: some View {
        NavigationStack {
            ZStack {
                Color.black.ignoresSafeArea()
                if let image = UIImage(contentsOfFile: app.photoStore.imageURL(for: photo).path) {
                    ScrollView([.horizontal, .vertical]) {
                        Image(uiImage: image)
                            .resizable()
                            .scaledToFit()
                            .frame(maxWidth: .infinity)
                    }
                } else {
                    PSEmptyState(icon: "photo", title: "Image missing", message: "The local file could not be loaded.")
                }
            }
            .safeAreaInset(edge: .bottom) {
                VStack(spacing: 10) {
                    HStack(spacing: 8) {
                        PSBadge(text: photo.resolutionLabel, tone: .neutral)
                        PSBadge(text: photo.isHDR ? "HDR capture" : "SDR", tone: photo.isHDR ? .purple : .neutral)
                        PSBadge(text: photo.savedToLibrary ? "In Photos" : "CamLink only", tone: photo.savedToLibrary ? .success : .warning)
                        Spacer()
                    }
                    HStack(spacing: 10) {
                        PSButton(title: "Share", systemImage: "square.and.arrow.up", kind: .secondary, fullWidth: true) {
                            shareItems = app.photoStore.shareItems(for: photo)
                            showShare = true
                        }
                        PSButton(title: "Delete", systemImage: "trash", kind: .danger) {
                            showDeleteConfirm = true
                        }
                    }
                }
                .padding(14)
                .background(.ultraThinMaterial)
                .background(PSTheme.background.opacity(0.9))
            }
            .navigationTitle(photo.lensName)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                }
            }
        }
        .preferredColorScheme(.dark)
        .sheet(isPresented: $showShare) {
            PSShareSheet(items: shareItems)
        }
        .confirmationDialog("Delete this capture?", isPresented: $showDeleteConfirm, titleVisibility: .visible) {
            Button("Delete", role: .destructive) {
                app.photoStore.delete(photo)
                dismiss()
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("This removes the local file. A copy saved to Photos remains.")
        }
    }
}

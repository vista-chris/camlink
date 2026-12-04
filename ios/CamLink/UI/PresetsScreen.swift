import SwiftUI

struct PresetsScreen: View {
    @EnvironmentObject private var app: AppState
    @State private var showCreate = false
    @State private var pendingDelete: CameraPreset?
    @State private var showDeleteConfirm = false

    private let columns = [GridItem(.adaptive(minimum: 260), spacing: 12)]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                PSPageHeader(
                    eyebrow: "Looks & setups",
                    title: "Presets",
                    subtitle: "Apply a complete capture and distribution setup. Built-in presets are suggestions; custom presets snapshot the current camera configuration."
                ) {
                    PSButton(title: "New preset", systemImage: "plus", kind: .primary) {
                        showCreate = true
                    }
                }

                if app.camera.capabilities.maxPhotoWidth == 0 {
                    PSBanner(
                        title: "Camera capabilities not detected yet",
                        message: "Presets can be saved, but resolutions cannot be checked against this lens until the camera starts.",
                        tone: .warning,
                        icon: "camera"
                    )
                }

                LazyVGrid(columns: columns, spacing: 12) {
                    ForEach(app.presets.presets) { preset in
                        PresetCard(preset: preset) {
                            app.applyPreset(preset)
                        } onDuplicate: {
                            let copy = app.presets.duplicate(preset)
                            app.toast.show("Duplicated as “\(copy.name)”.", tone: .info)
                        } onDelete: {
                            pendingDelete = preset
                            showDeleteConfirm = true
                        } onUpdateFromCurrent: {
                            app.presets.updateSnapshot(of: preset, with: PresetSnapshot(settings: app.settings))
                            app.toast.show("Preset updated from current settings.", tone: .success)
                        }
                    }
                }
            }
            .frame(maxWidth: 1120, alignment: .leading)
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .center)
        }
        .background(PSTheme.background)
        .sheet(isPresented: $showCreate) {
            PresetEditorSheet()
                .environmentObject(app)
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
        .confirmationDialog("Delete this preset?", isPresented: $showDeleteConfirm, titleVisibility: .visible) {
            Button("Delete", role: .destructive) {
                if let pendingDelete { app.presets.delete(pendingDelete) }
                pendingDelete = nil
            }
            Button("Cancel", role: .cancel) { pendingDelete = nil }
        } message: {
            Text("Built-in presets cannot be deleted. Custom presets are removed immediately.")
        }
    }
}

private struct PresetCard: View {
    @EnvironmentObject private var app: AppState
    let preset: CameraPreset
    let onApply: () -> Void
    let onDuplicate: () -> Void
    let onDelete: () -> Void
    let onUpdateFromCurrent: () -> Void

    var body: some View {
        PSCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .top) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(PSTheme.surfaceHighlight)
                            .frame(width: 42, height: 42)
                        Image(systemName: preset.icon.systemImage)
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(PSTheme.accent)
                    }
                    VStack(alignment: .leading, spacing: 3) {
                        Text(preset.name)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(PSTheme.textPrimary)
                        Text(preset.isBuiltIn ? "Built-in" : "Custom")
                            .font(.system(size: 10, weight: .medium))
                            .foregroundStyle(PSTheme.textTertiary)
                    }
                    Spacer()
                    Menu {
                        Button(action: onDuplicate) {
                            Label("Duplicate", systemImage: "plus.square.on.square")
                        }
                        if !preset.isBuiltIn {
                            Button(action: onUpdateFromCurrent) {
                                Label("Update from current settings", systemImage: "arrow.triangle.2.circlepath")
                            }
                            Button(role: .destructive, action: onDelete) {
                                Label("Delete", systemImage: "trash")
                            }
                        }
                    } label: {
                        Image(systemName: "ellipsis")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(PSTheme.textSecondary)
                            .frame(width: 30, height: 30)
                    }
                }

                Text(preset.description)
                    .font(.system(size: 12))
                    .foregroundStyle(PSTheme.textSecondary)
                    .lineLimit(3)
                    .fixedSize(horizontal: false, vertical: true)

                HStack(spacing: 5) {
                    PSBadge(text: preset.snapshot.resolutionID.shortLabel, tone: .neutral)
                    PSBadge(text: "\(preset.snapshot.fps) fps", tone: .neutral)
                    PSBadge(text: PSFormat.bitrate(preset.snapshot.bitrateKbps), tone: .neutral)
                    if preset.snapshot.audioEnabled { PSBadge(text: "mic", tone: .success, icon: "mic") }
                }

                if !isResolutionSupported {
                    Text("This device does not expose \(preset.snapshot.resolutionID.shortLabel). Applying will fall back to the closest supported resolution.")
                        .font(.system(size: 10))
                        .foregroundStyle(PSTheme.warning)
                }

                HStack {
                    PSButton(title: "Apply preset", systemImage: "wand.and.stars", kind: .secondary) {
                        onApply()
                    }
                    Spacer()
                    if preset.snapshot.monitorLUT != .off {
                        Image(systemName: "camera.filters")
                            .foregroundStyle(PSTheme.textTertiary)
                            .accessibilityLabel("Monitoring LUT preview only")
                    }
                }
            }
        }
    }

    private var isResolutionSupported: Bool {
        let supported = app.camera.capabilities.supportedResolutionIDs
        return supported.isEmpty || supported.contains(preset.snapshot.resolutionID)
    }
}

private struct PresetEditorSheet: View {
    @EnvironmentObject private var app: AppState
    @Environment(\.dismiss) private var dismiss

    @State private var name = ""
    @State private var description = ""
    @State private var icon: PresetIcon = .sparkles

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    PSCard {
                        VStack(alignment: .leading, spacing: 12) {
                            PSEyebrow(text: "Preset details")
                            PSFieldLabel(text: "Name")
                            PSTextField(placeholder: "Sunday service", text: $name)
                            PSFieldLabel(text: "Description")
                            PSTextField(placeholder: "What this preset is for", text: $description)
                            PSFieldLabel(text: "Icon")
                            LazyVGrid(columns: [GridItem(.adaptive(minimum: 42), spacing: 8)], spacing: 8) {
                                ForEach(PresetIcon.allCases) { option in
                                    Button {
                                        icon = option
                                    } label: {
                                        Image(systemName: option.systemImage)
                                            .font(.system(size: 16, weight: .semibold))
                                            .foregroundStyle(icon == option ? PSTheme.accent : PSTheme.textSecondary)
                                            .frame(width: 42, height: 42)
                                            .background(icon == option ? PSTheme.accentSoft : PSTheme.backgroundRaised)
                                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                            .overlay(
                                                RoundedRectangle(cornerRadius: 10, style: .continuous)
                                                    .stroke(icon == option ? PSTheme.accent.opacity(0.4) : PSTheme.stroke, lineWidth: 1)
                                            )
                                    }
                                    .buttonStyle(PSPressableStyle())
                                }
                            }
                        }
                    }

                    PSCard {
                        VStack(alignment: .leading, spacing: 10) {
                            PSEyebrow(text: "Snapshot")
                            PSInfoRow(label: "Resolution", value: app.settings.resolutionID.shortLabel)
                            PSInfoRow(label: "Frame rate", value: "\(app.settings.fps) fps")
                            PSInfoRow(label: "Bitrate target", value: PSFormat.bitrate(app.settings.bitrateKbps))
                            PSInfoRow(label: "Visibility", value: app.settings.visibility.label)
                            PSInfoRow(label: "Viewer limit", value: "\(app.settings.maxViewers)")
                            PSInfoRow(label: "Audio", value: app.settings.audioEnabled ? "Enabled" : "Off")
                            Text("The preset stores the current settings. Device-specific controls such as lens and server URL are intentionally not included.")
                                .font(.system(size: 10))
                                .foregroundStyle(PSTheme.textTertiary)
                        }
                    }
                }
                .padding(16)
            }
            .background(PSTheme.background.ignoresSafeArea())
            .navigationTitle("New preset")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        app.savePreset(name: name, description: description, icon: icon)
                        dismiss()
                    }
                    .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
        .preferredColorScheme(.dark)
    }
}

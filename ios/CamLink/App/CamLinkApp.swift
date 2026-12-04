import SwiftUI

struct RootView: View {
    @EnvironmentObject private var app: AppState
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    var body: some View {
        ZStack {
            PSTheme.background.ignoresSafeArea()

            if horizontalSizeClass == .regular {
                HStack(spacing: 0) {
                    PSSideRail()
                    content
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            } else {
                content
                    .safeAreaInset(edge: .bottom, spacing: 0) {
                        PSTabBar()
                    }
            }

            PSToastHost()
                .zIndex(20)
        }
        .preferredColorScheme(.dark)
        .tint(PSTheme.accent)
        .task { app.startup() }
    }

    @ViewBuilder
    private var content: some View {
        switch app.selectedTab {
        case .camera:
            CameraScreen()
        case .connections:
            ConnectionsScreen()
        case .presets:
            PresetsScreen()
        case .gallery:
            GalleryScreen()
        case .settings:
            SettingsScreen()
        }
    }
}

private struct PSSideRail: View {
    @EnvironmentObject private var app: AppState

    var body: some View {
        VStack(spacing: 10) {
            brand
                .padding(.top, 18)
                .padding(.bottom, 14)

            ForEach(AppTab.allCases) { tab in
                Button {
                    app.selectedTab = tab
                } label: {
                    VStack(spacing: 5) {
                        ZStack(alignment: .topTrailing) {
                            Image(systemName: tab.icon)
                                .font(.system(size: 18, weight: .semibold))
                                .frame(width: 44, height: 30)
                            if tab == .connections, app.streaming.isBroadcasting {
                                Circle()
                                    .fill(app.streaming.phase == .live ? PSTheme.success : PSTheme.warning)
                                    .frame(width: 6, height: 6)
                                    .offset(x: 2, y: -1)
                            }
                        }
                        Text(tab.title)
                            .font(.system(size: 10, weight: .medium))
                    }
                    .foregroundStyle(app.selectedTab == tab ? PSTheme.accent : PSTheme.textSecondary)
                    .frame(width: 68, height: 56)
                    .background(
                        RoundedRectangle(cornerRadius: 13, style: .continuous)
                            .fill(app.selectedTab == tab ? PSTheme.accentSoft : .clear)
                    )
                }
                .buttonStyle(PSPressableStyle())
            }

            Spacer()

            VStack(spacing: 6) {
                PSStatusDot(color: app.streaming.phase == .live ? PSTheme.success : (app.streaming.isBroadcasting ? PSTheme.warning : PSTheme.textTertiary))
                Text(app.streaming.phase.label)
                    .font(.system(size: 9, weight: .semibold))
                    .foregroundStyle(PSTheme.textTertiary)
            }
            .padding(.bottom, 20)
        }
        .frame(width: 92)
        .frame(maxHeight: .infinity)
        .background(PSTheme.backgroundRaised)
        .overlay(alignment: .trailing) {
            Rectangle().fill(PSTheme.stroke).frame(width: 1)
        }
    }

    private var brand: some View {
        VStack(spacing: 8) {
            ZStack {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(PSTheme.surfaceRaised)
                    .frame(width: 44, height: 44)
                Image(systemName: "camera.viewfinder")
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(PSTheme.accent)
            }
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(PSTheme.strokeStrong, lineWidth: 1)
                    .frame(width: 44, height: 44)
            )
            Text("CamLink")
                .font(.system(size: 9, weight: .semibold))
                .foregroundStyle(PSTheme.textTertiary)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
    }
}

private struct PSTabBar: View {
    @EnvironmentObject private var app: AppState

    var body: some View {
        HStack(spacing: 0) {
            ForEach(AppTab.allCases) { tab in
                Button {
                    app.selectedTab = tab
                } label: {
                    VStack(spacing: 5) {
                        ZStack(alignment: .topTrailing) {
                            Image(systemName: tab.icon)
                                .font(.system(size: 18, weight: .semibold))
                            if tab == .connections, app.streaming.isBroadcasting {
                                Circle()
                                    .fill(app.streaming.phase == .live ? PSTheme.success : PSTheme.warning)
                                    .frame(width: 6, height: 6)
                                    .offset(x: 4, y: -3)
                            }
                        }
                        Text(tab.title)
                            .font(.system(size: 10, weight: .semibold))
                    }
                    .foregroundStyle(app.selectedTab == tab ? PSTheme.accent : PSTheme.textTertiary)
                    .frame(maxWidth: .infinity)
                    .frame(height: 56)
                }
                .buttonStyle(PSPressableStyle())
            }
        }
        .padding(.top, 6)
        .background(
            PSTheme.backgroundRaised
                .overlay(alignment: .top) { Rectangle().fill(PSTheme.stroke).frame(height: 1) }
                .ignoresSafeArea(edges: .bottom)
        )
    }
}

@main
struct CamLinkApp: App {
    @StateObject private var app = AppState()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(app)
                .environmentObject(app.toast)
                .onChange(of: scenePhase) { newPhase in
                    app.handleScenePhase(newPhase)
                }
        }
    }
}

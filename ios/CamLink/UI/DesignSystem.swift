import SwiftUI
import CoreImage
import CoreImage.CIFilterBuiltins
import UIKit

// MARK: - Theme

enum PSTheme {
    static let background = Color(hex: 0x0B0D10)
    static let backgroundRaised = Color(hex: 0x0F1217)
    static let surface = Color(hex: 0x12161C)
    static let surfaceRaised = Color(hex: 0x171C24)
    static let surfaceHighlight = Color(hex: 0x1D2430)
    static let stroke = Color(hex: 0x232A35)
    static let strokeStrong = Color(hex: 0x303A49)
    static let textPrimary = Color(hex: 0xF2F5F9)
    static let textSecondary = Color(hex: 0x8C98A8)
    static let textTertiary = Color(hex: 0x5E6A7A)
    static let accent = Color(hex: 0x3B82F6)
    static let accentSoft = Color(hex: 0x3B82F6).opacity(0.15)
    static let success = Color(hex: 0x34D399)
    static let warning = Color(hex: 0xF59E0B)
    static let danger = Color(hex: 0xEF4444)
    static let purple = Color(hex: 0xA78BFA)
    static let corner: CGFloat = 18
    static let cornerSmall: CGFloat = 12
}

extension Color {
    init(hex: UInt32, opacity: Double = 1) {
        self.init(
            .sRGB,
            red: Double((hex >> 16) & 0xFF) / 255,
            green: Double((hex >> 8) & 0xFF) / 255,
            blue: Double(hex & 0xFF) / 255,
            opacity: opacity
        )
    }
}

extension Font {
    static func psEyebrow() -> Font { .system(size: 11, weight: .semibold, design: .default) }
    static func psTitle() -> Font { .system(size: 30, weight: .bold, design: .default) }
    static func psMono(_ size: CGFloat, weight: Font.Weight = .medium) -> Font {
        .system(size: size, weight: weight, design: .monospaced)
    }
}

// MARK: - Cards & headers

struct PSCard<Content: View>: View {
    var padding: CGFloat
    var fill: Color
    let content: Content

    init(padding: CGFloat = 16, fill: Color = PSTheme.surface, @ViewBuilder content: () -> Content) {
        self.padding = padding
        self.fill = fill
        self.content = content()
    }

    var body: some View {
        content
            .padding(padding)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(fill)
            .clipShape(RoundedRectangle(cornerRadius: PSTheme.corner, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: PSTheme.corner, style: .continuous)
                    .stroke(PSTheme.stroke, lineWidth: 1)
            )
    }
}

struct PSEyebrow: View {
    let text: String
    var color: Color = PSTheme.textTertiary

    var body: some View {
        Text(text.uppercased())
            .font(.psEyebrow())
            .tracking(1.8)
            .foregroundStyle(color)
    }
}

struct PSSectionHeader: View {
    let eyebrow: String?
    let title: String
    var subtitle: String?
    var trailing: AnyView?

    init(_ title: String, eyebrow: String? = nil, subtitle: String? = nil) {
        self.title = title
        self.eyebrow = eyebrow
        self.subtitle = subtitle
        self.trailing = nil
    }

    init<T: View>(_ title: String, eyebrow: String? = nil, subtitle: String? = nil, @ViewBuilder trailing: () -> T) {
        self.title = title
        self.eyebrow = eyebrow
        self.subtitle = subtitle
        self.trailing = AnyView(trailing())
    }

    var body: some View {
        HStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 6) {
                if let eyebrow { PSEyebrow(text: eyebrow) }
                Text(title)
                    .font(.system(size: 24, weight: .bold))
                    .foregroundStyle(PSTheme.textPrimary)
                if let subtitle {
                    Text(subtitle)
                        .font(.system(size: 13))
                        .foregroundStyle(PSTheme.textSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            Spacer(minLength: 12)
            if let trailing { trailing }
        }
    }
}

struct PSPageHeader: View {
    let eyebrow: String
    let title: String
    let subtitle: String
    var trailing: AnyView?

    init(eyebrow: String, title: String, subtitle: String) {
        self.eyebrow = eyebrow
        self.title = title
        self.subtitle = subtitle
        self.trailing = nil
    }

    init<T: View>(eyebrow: String, title: String, subtitle: String, @ViewBuilder trailing: () -> T) {
        self.eyebrow = eyebrow
        self.title = title
        self.subtitle = subtitle
        self.trailing = AnyView(trailing())
    }

    var body: some View {
        HStack(alignment: .top, spacing: 16) {
            VStack(alignment: .leading, spacing: 8) {
                PSEyebrow(text: eyebrow)
                Text(title)
                    .font(.psTitle())
                    .foregroundStyle(PSTheme.textPrimary)
                Text(subtitle)
                    .font(.system(size: 14))
                    .foregroundStyle(PSTheme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 8)
            if let trailing { trailing }
        }
    }
}

// MARK: - Badges & status

enum PSBadgeTone {
    case neutral, accent, success, warning, danger, purple

    var color: Color {
        switch self {
        case .neutral: return PSTheme.textSecondary
        case .accent: return PSTheme.accent
        case .success: return PSTheme.success
        case .warning: return PSTheme.warning
        case .danger: return PSTheme.danger
        case .purple: return PSTheme.purple
        }
    }
}

struct PSBadge: View {
    let text: String
    var tone: PSBadgeTone = .neutral
    var icon: String? = nil
    var dot: Bool = false

    var body: some View {
        HStack(spacing: 6) {
            if dot {
                Circle().fill(tone.color).frame(width: 6, height: 6)
            }
            if let icon {
                Image(systemName: icon).font(.system(size: 10, weight: .semibold))
            }
            Text(text)
                .font(.system(size: 11, weight: .semibold))
                .tracking(0.6)
        }
        .foregroundStyle(tone.color)
        .padding(.horizontal, 9)
        .padding(.vertical, 5)
        .background(tone.color.opacity(0.12))
        .clipShape(Capsule())
        .overlay(Capsule().stroke(tone.color.opacity(0.28), lineWidth: 1))
    }
}

struct PSStatusDot: View {
    let color: Color
    var body: some View {
        Circle()
            .fill(color)
            .frame(width: 7, height: 7)
            .shadow(color: color.opacity(0.8), radius: 4)
    }
}

struct PSInfoRow: View {
    let label: String
    let value: String
    var valueColor: Color = PSTheme.textPrimary

    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            Text(label)
                .font(.system(size: 13))
                .foregroundStyle(PSTheme.textSecondary)
            Spacer(minLength: 12)
            Text(value)
                .font(.psMono(13))
                .foregroundStyle(valueColor)
                .multilineTextAlignment(.trailing)
        }
    }
}

struct PSCardDivider: View {
    var body: some View {
        Rectangle().fill(PSTheme.stroke).frame(height: 1)
    }
}

// MARK: - Buttons

enum PSButtonKind {
    case primary, secondary, ghost, danger, success

    var background: Color {
        switch self {
        case .primary: return PSTheme.accent
        case .secondary: return PSTheme.surfaceHighlight
        case .ghost: return .clear
        case .danger: return PSTheme.danger.opacity(0.16)
        case .success: return PSTheme.success
        }
    }

    var foreground: Color {
        switch self {
        case .primary, .success: return .white
        case .secondary, .ghost: return PSTheme.textPrimary
        case .danger: return PSTheme.danger
        }
    }

    var border: Color {
        switch self {
        case .primary: return PSTheme.accent.opacity(0.6)
        case .secondary: return PSTheme.strokeStrong
        case .ghost: return .clear
        case .danger: return PSTheme.danger.opacity(0.35)
        case .success: return PSTheme.success.opacity(0.6)
        }
    }
}

struct PSPressableStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.975 : 1)
            .opacity(configuration.isPressed ? 0.82 : 1)
            .animation(.easeOut(duration: 0.14), value: configuration.isPressed)
    }
}

struct PSButton: View {
    let title: String
    var systemImage: String? = nil
    var kind: PSButtonKind = .primary
    var isLoading: Bool = false
    var isDisabled: Bool = false
    var fullWidth: Bool = false
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                if isLoading {
                    ProgressView().tint(kind.foreground).scaleEffect(0.75)
                } else if let systemImage {
                    Image(systemName: systemImage).font(.system(size: 14, weight: .semibold))
                }
                Text(title)
                    .font(.system(size: 14, weight: .semibold))
                    .lineLimit(1)
            }
            .foregroundStyle(kind.foreground)
            .padding(.horizontal, 18)
            .frame(height: 44)
            .frame(maxWidth: fullWidth ? .infinity : nil)
            .background(kind.background)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(kind.border, lineWidth: 1)
            )
            .opacity(isDisabled ? 0.45 : 1)
        }
        .buttonStyle(PSPressableStyle())
        .disabled(isDisabled || isLoading)
    }
}

struct PSIconButton: View {
    let systemImage: String
    var size: CGFloat = 44
    var tint: Color = PSTheme.textPrimary
    var background: Color = PSTheme.surfaceRaised
    var isActive: Bool = false
    var isDisabled: Bool = false
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(isActive ? PSTheme.accent : tint)
                .frame(width: size, height: size)
                .background(isActive ? PSTheme.accentSoft : background)
                .clipShape(Circle())
                .overlay(Circle().stroke(isActive ? PSTheme.accent.opacity(0.45) : PSTheme.stroke, lineWidth: 1))
                .opacity(isDisabled ? 0.4 : 1)
        }
        .buttonStyle(PSPressableStyle())
        .disabled(isDisabled)
    }
}

// MARK: - Controls

struct PSSegmented<Value: Hashable>: View {
    let options: [(value: Value, label: String)]
    @Binding var selection: Value
    var disabledValues: Set<Value> = []

    var body: some View {
        HStack(spacing: 3) {
            ForEach(options.indices, id: \.self) { index in
                let option = options[index]
                Button {
                    selection = option.value
                } label: {
                    Text(option.label)
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(selection == option.value ? PSTheme.textPrimary : PSTheme.textSecondary)
                        .frame(maxWidth: .infinity)
                        .frame(height: 34)
                        .background(
                            RoundedRectangle(cornerRadius: 9, style: .continuous)
                                .fill(selection == option.value ? PSTheme.surfaceHighlight : .clear)
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 9, style: .continuous)
                                .stroke(selection == option.value ? PSTheme.strokeStrong : .clear, lineWidth: 1)
                        )
                        .opacity(disabledValues.contains(option.value) ? 0.4 : 1)
                }
                .buttonStyle(PSPressableStyle())
                .disabled(disabledValues.contains(option.value))
            }
        }
        .padding(3)
        .background(PSTheme.backgroundRaised)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(PSTheme.stroke, lineWidth: 1)
        )
    }
}

struct PSToggleRow: View {
    let title: String
    var detail: String? = nil
    @Binding var isOn: Bool
    var isDisabled: Bool = false
    var badge: String? = nil

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(title)
                        .font(.system(size: 14, weight: .medium))
                        .foregroundStyle(PSTheme.textPrimary)
                    if let badge { PSBadge(text: badge, tone: .neutral) }
                }
                if let detail {
                    Text(detail)
                        .font(.system(size: 12))
                        .foregroundStyle(PSTheme.textTertiary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            Spacer(minLength: 8)
            Toggle("", isOn: $isOn)
                .labelsHidden()
                .tint(PSTheme.accent)
                .disabled(isDisabled)
                .opacity(isDisabled ? 0.45 : 1)
        }
        .contentShape(Rectangle())
    }
}

struct PSFieldLabel: View {
    let text: String
    var hint: String? = nil

    var body: some View {
        HStack {
            Text(text.uppercased())
                .font(.psEyebrow())
                .tracking(1.2)
                .foregroundStyle(PSTheme.textTertiary)
            Spacer()
            if let hint {
                Text(hint)
                    .font(.system(size: 11))
                    .foregroundStyle(PSTheme.textTertiary)
            }
        }
    }
}

struct PSTextField: View {
    let placeholder: String
    @Binding var text: String
    var isSecure: Bool = false
    var keyboard: UIKeyboardType = .default

    var body: some View {
        Group {
            if isSecure {
                SecureField(placeholder, text: $text)
            } else {
                TextField(placeholder, text: $text)
                    .keyboardType(keyboard)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
            }
        }
        .font(.system(size: 14))
        .foregroundStyle(PSTheme.textPrimary)
        .padding(.horizontal, 14)
        .frame(height: 44)
        .background(PSTheme.backgroundRaised)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(PSTheme.stroke, lineWidth: 1)
        )
    }
}

struct PSSliderRow: View {
    let title: String
    let valueLabel: String
    @Binding var value: Double
    let range: ClosedRange<Double>
    var isDisabled: Bool = false

    var body: some View {
        VStack(spacing: 8) {
            HStack {
                Text(title)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(PSTheme.textPrimary)
                Spacer()
                Text(valueLabel)
                    .font(.psMono(12))
                    .foregroundStyle(PSTheme.textSecondary)
            }
            Slider(value: $value, in: range)
                .tint(PSTheme.accent)
                .disabled(isDisabled)
                .opacity(isDisabled ? 0.45 : 1)
        }
    }
}

// MARK: - Banners, stats, empty state

struct PSBanner: View {
    let title: String
    var message: String? = nil
    var tone: PSBadgeTone = .accent
    var icon: String = "info.circle"
    var actionTitle: String? = nil
    var action: (() -> Void)? = nil

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: icon)
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(tone.color)
                .padding(.top, 1)
            VStack(alignment: .leading, spacing: 3) {
                Text(title)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(PSTheme.textPrimary)
                if let message {
                    Text(message)
                        .font(.system(size: 12))
                        .foregroundStyle(PSTheme.textSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            Spacer(minLength: 8)
            if let actionTitle, let action {
                Button(actionTitle, action: action)
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(tone.color)
            }
        }
        .padding(12)
        .background(tone.color.opacity(0.08))
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(tone.color.opacity(0.22), lineWidth: 1)
        )
    }
}

struct PSStatTile: View {
    let label: String
    let value: String
    var unit: String? = nil
    var detail: String? = nil
    var valueColor: Color = PSTheme.textPrimary

    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            Text(label.uppercased())
                .font(.psEyebrow())
                .tracking(1.2)
                .foregroundStyle(PSTheme.textTertiary)
            HStack(alignment: .firstTextBaseline, spacing: 3) {
                Text(value)
                    .font(.psMono(20, weight: .semibold))
                    .foregroundStyle(valueColor)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                if let unit {
                    Text(unit)
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(PSTheme.textTertiary)
                }
            }
            if let detail {
                Text(detail)
                    .font(.system(size: 11))
                    .foregroundStyle(PSTheme.textTertiary)
                    .lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(13)
        .background(PSTheme.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(PSTheme.stroke, lineWidth: 1)
        )
    }
}

struct PSEmptyState: View {
    let icon: String
    let title: String
    let message: String
    var actionTitle: String? = nil
    var action: (() -> Void)? = nil

    var body: some View {
        VStack(spacing: 12) {
            Image(systemName: icon)
                .font(.system(size: 30, weight: .light))
                .foregroundStyle(PSTheme.textTertiary)
            Text(title)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(PSTheme.textPrimary)
            Text(message)
                .font(.system(size: 13))
                .foregroundStyle(PSTheme.textSecondary)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 300)
            if let actionTitle, let action {
                PSButton(title: actionTitle, kind: .secondary, action: action)
                    .padding(.top, 4)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 38)
        .padding(.horizontal, 20)
    }
}

struct PSLevelMeter: View {
    let level: Float
    var height: CGFloat = 4

    var body: some View {
        GeometryReader { geometry in
            ZStack(alignment: .leading) {
                Capsule().fill(PSTheme.surfaceHighlight)
                Capsule()
                    .fill(level > 0.85 ? PSTheme.danger : (level > 0.6 ? PSTheme.warning : PSTheme.success))
                    .frame(width: max(0, geometry.size.width * CGFloat(min(max(level, 0), 1))))
                    .animation(.easeOut(duration: 0.09), value: level)
            }
        }
        .frame(height: height)
    }
}

// MARK: - Viewfinder overlays

struct PSGridOverlay: View {
    let mode: GridMode
    let safeArea: Bool
    let showLevel: Bool
    let roll: Double

    var body: some View {
        GeometryReader { geo in
            ZStack {
                if mode == .thirds {
                    Path { path in
                        for index in 1...2 {
                            let x = geo.size.width * CGFloat(index) / 3
                            path.move(to: CGPoint(x: x, y: 0))
                            path.addLine(to: CGPoint(x: x, y: geo.size.height))
                            let y = geo.size.height * CGFloat(index) / 3
                            path.move(to: CGPoint(x: 0, y: y))
                            path.addLine(to: CGPoint(x: geo.size.width, y: y))
                        }
                    }
                    .stroke(Color.white.opacity(0.18), lineWidth: 0.7)
                }
                if mode == .crosshair {
                    Path { path in
                        let center = CGPoint(x: geo.size.width / 2, y: geo.size.height / 2)
                        path.move(to: CGPoint(x: center.x, y: center.y - 20))
                        path.addLine(to: CGPoint(x: center.x, y: center.y + 20))
                        path.move(to: CGPoint(x: center.x - 20, y: center.y))
                        path.addLine(to: CGPoint(x: center.x + 20, y: center.y))
                        path.addEllipse(in: CGRect(x: center.x - 34, y: center.y - 34, width: 68, height: 68))
                    }
                    .stroke(Color.white.opacity(0.26), lineWidth: 0.8)
                }
                if safeArea {
                    Path { path in
                        let action = CGRect(x: geo.size.width * 0.05, y: geo.size.height * 0.05, width: geo.size.width * 0.9, height: geo.size.height * 0.9)
                        let title = CGRect(x: geo.size.width * 0.1, y: geo.size.height * 0.1, width: geo.size.width * 0.8, height: geo.size.height * 0.8)
                        path.addRect(action)
                        path.addRect(title)
                    }
                    .stroke(Color.white.opacity(0.24), style: StrokeStyle(lineWidth: 0.8, dash: [5, 5]))
                }
                if showLevel {
                    let width = min(geo.size.width * 0.46, 240)
                    let offset = geo.size.height * 0.29
                    ZStack {
                        Path { path in
                            path.move(to: CGPoint(x: geo.size.width / 2 - width / 2, y: geo.size.height / 2))
                            path.addLine(to: CGPoint(x: geo.size.width / 2 - 22, y: geo.size.height / 2))
                            path.move(to: CGPoint(x: geo.size.width / 2 + 22, y: geo.size.height / 2))
                            path.addLine(to: CGPoint(x: geo.size.width / 2 + width / 2, y: geo.size.height / 2))
                            path.move(to: CGPoint(x: geo.size.width / 2, y: geo.size.height / 2 - offset))
                            path.addLine(to: CGPoint(x: geo.size.width / 2, y: geo.size.height / 2 + offset))
                        }
                        .stroke(
                            abs(roll) < 1.2 ? PSTheme.success : Color.white.opacity(0.5),
                            style: StrokeStyle(lineWidth: 1.2, lineCap: .round)
                        )
                    }
                    .rotationEffect(.degrees(roll))
                    .animation(.easeOut(duration: 0.16), value: roll)
                }
            }
        }
        .allowsHitTesting(false)
    }
}

struct PSFocusReticle: View {
    var body: some View {
        RoundedRectangle(cornerRadius: 4, style: .continuous)
            .stroke(PSTheme.warning, lineWidth: 1.5)
            .frame(width: 74, height: 74)
            .overlay(
                Rectangle().fill(PSTheme.warning).frame(width: 1, height: 12)
            )
            .shadow(color: .black.opacity(0.5), radius: 3)
    }
}

// MARK: - QR / share

struct PSQRCodeView: View {
    let text: String
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(Color.white)
            if let image {
                Image(uiImage: image)
                    .interpolation(.none)
                    .resizable()
                    .scaledToFit()
                    .padding(16)
            } else {
                Image(systemName: "qrcode")
                    .font(.system(size: 42))
                    .foregroundStyle(.black.opacity(0.3))
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .onAppear(perform: regenerate)
        .onChange(of: text) { _ in regenerate() }
        .accessibilityLabel("Viewer link QR code")
    }

    private func regenerate() {
        guard let data = text.data(using: .utf8) else { return }
        let filter = CIFilter.qrCodeGenerator()
        filter.message = data
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 10, y: 10))
        let context = CIContext()
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return }
        image = UIImage(cgImage: cgImage)
    }
}

struct PSShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

// MARK: - Toasts

enum PSToastTone {
    case info, success, warning, error

    var color: Color {
        switch self {
        case .info: return PSTheme.accent
        case .success: return PSTheme.success
        case .warning: return PSTheme.warning
        case .error: return PSTheme.danger
        }
    }

    var icon: String {
        switch self {
        case .info: return "info.circle.fill"
        case .success: return "checkmark.circle.fill"
        case .warning: return "exclamationmark.triangle.fill"
        case .error: return "xmark.octagon.fill"
        }
    }
}

struct PSToast: Identifiable, Equatable {
    let id = UUID()
    let message: String
    let tone: PSToastTone
    let icon: String

    static func == (lhs: PSToast, rhs: PSToast) -> Bool { lhs.id == rhs.id }
}

@MainActor
final class ToastCenter: ObservableObject {
    @Published private(set) var current: PSToast?
    private var dismissTask: Task<Void, Never>?

    func show(_ message: String, tone: PSToastTone = .info) {
        dismissTask?.cancel()
        let toast = PSToast(message: message, tone: tone, icon: tone.icon)
        withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) {
            current = toast
        }
        dismissTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 3_400_000_000)
            guard !Task.isCancelled else { return }
            await MainActor.run {
                guard self?.current?.id == toast.id else { return }
                withAnimation(.easeOut(duration: 0.22)) { self?.current = nil }
            }
        }
    }

    func dismiss() {
        dismissTask?.cancel()
        withAnimation(.easeOut(duration: 0.18)) { current = nil }
    }
}

struct PSToastView: View {
    let toast: PSToast

    var body: some View {
        HStack(spacing: 9) {
            Image(systemName: toast.icon)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(toast.tone.color)
            Text(toast.message)
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(PSTheme.textPrimary)
                .lineLimit(3)
        }
        .padding(.horizontal, 15)
        .padding(.vertical, 11)
        .background(.ultraThinMaterial)
        .background(PSTheme.surfaceRaised.opacity(0.92))
        .clipShape(Capsule())
        .overlay(Capsule().stroke(toast.tone.color.opacity(0.35), lineWidth: 1))
        .shadow(color: .black.opacity(0.5), radius: 18, y: 6)
        .padding(.horizontal, 20)
    }
}

struct PSToastHost: View {
    @EnvironmentObject var toast: ToastCenter

    var body: some View {
        VStack {
            if let current = toast.current {
                PSToastView(toast: current)
                    .transition(.move(edge: .top).combined(with: .opacity))
                    .onTapGesture { toast.dismiss() }
                    .padding(.top, 8)
            }
            Spacer()
        }
        .animation(.spring(response: 0.35, dampingFraction: 0.86), value: toast.current)
    }
}

// MARK: - Formatting

enum PSFormat {
    static func duration(_ seconds: Int) -> String {
        let safe = max(0, seconds)
        let hours = safe / 3600
        let minutes = (safe % 3600) / 60
        let secs = safe % 60
        if hours > 0 { return String(format: "%d:%02d:%02d", hours, minutes, secs) }
        return String(format: "%02d:%02d", minutes, secs)
    }

    static func timeRemaining(_ date: Date?) -> String {
        guard let date else { return "—" }
        let seconds = Int(date.timeIntervalSinceNow)
        guard seconds > 0 else { return "Expired" }
        let hours = seconds / 3600
        let minutes = (seconds % 3600) / 60
        if hours > 0 { return "\(hours)h \(minutes)m" }
        return "\(minutes)m"
    }

    static func relative(_ date: Date) -> String {
        let formatter = RelativeDateTimeFormatter()
        formatter.unitsStyle = .short
        return formatter.localizedString(for: date, relativeTo: Date())
    }

    static func bitrate(_ kbps: Int) -> String {
        if kbps >= 1000 { return String(format: "%.1f Mbps", Double(kbps) / 1000) }
        return "\(kbps) kbps"
    }

    static func bytes(_ bytes: Int) -> String {
        ByteCountFormatter.string(fromByteCount: Int64(bytes), countStyle: .file)
    }
}

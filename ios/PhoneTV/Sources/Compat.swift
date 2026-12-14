import SwiftUI

/// The few places iPhone and Apple TV differ, kept in one spot so every screen stays the same
/// code on both.
extension View {
    /// A small title bar on iPhone; Apple TV has no such bar.
    @ViewBuilder func inlineTitle() -> some View {
        #if os(tvOS)
        self
        #else
        self.navigationBarTitleDisplayMode(.inline)
        #endif
    }

    /// Codes the viewer may want to copy (sign-in codes) on iPhone.
    @ViewBuilder func copyable() -> some View {
        #if os(tvOS)
        self
        #else
        self.textSelection(.enabled)
        #endif
    }

    @ViewBuilder func halfSheet() -> some View {
        #if os(tvOS)
        self
        #else
        self.presentationDetents([.medium])
        #endif
    }

    @ViewBuilder func typing(_ kind: UIKeyboardType) -> some View {
        self.keyboardType(kind)
    }
}

extension DynamicViewContent {
    /// Swipe to remove on iPhone; on Apple TV a long press offers it instead.
    @ViewBuilder func removable(_ perform: @escaping (IndexSet) -> Void) -> some View {
        #if os(tvOS)
        self
        #else
        self.onDelete(perform: perform)
        #endif
    }
}

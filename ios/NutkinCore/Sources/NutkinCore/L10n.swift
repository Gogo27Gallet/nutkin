import Foundation

/// Français si le téléphone est en français, anglais sinon (comme sur Android).
public enum L10n {
    public static var french: Bool = Locale.preferredLanguages.first?.hasPrefix("fr") ?? false
}

public func tr(_ fr: String, _ en: String) -> String { L10n.french ? fr : en }

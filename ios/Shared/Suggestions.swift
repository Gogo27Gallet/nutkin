import Intents
import NutkinCore
import SwiftUI
import UIKit

/// « Nutkin · À cuisiner » proposé tout en haut de la feuille de partage d'iOS, après un ou deux partages.
/// C'est le mécanisme des suggestions d'iOS : c'est lui qui décide de l'ordre.
enum Suggestions {
    static func donate(_ p: Playlist) async {
        let intent = INSendMessageIntent(
            recipients: nil, outgoingMessageType: .outgoingMessageText, content: nil,
            speakableGroupName: INSpeakableString(spokenPhrase: p.name), conversationIdentifier: p.id,
            serviceName: nil, sender: nil, attachments: nil
        )
        intent.setImage(INImage(imageData: picture(p)), forParameterNamed: \.speakableGroupName)
        let interaction = INInteraction(intent: intent, response: nil)
        interaction.direction = .outgoing
        try? await interaction.donate()
    }

    static func forgetAll() { INInteraction.deleteAll(completion: nil) }

    private static func picture(_ p: Playlist) -> Data {
        let size = CGSize(width: 360, height: 360)
        return UIGraphicsImageRenderer(size: size).pngData { c in
            UIColor(Theme.color(p.hex)).setFill()
            c.fill(CGRect(origin: .zero, size: size))
            let text = p.emoji as NSString
            let attributes: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 200)]
            let s = text.size(withAttributes: attributes)
            text.draw(at: CGPoint(x: (size.width - s.width) / 2, y: (size.height - s.height) / 2), withAttributes: attributes)
        }
    }
}

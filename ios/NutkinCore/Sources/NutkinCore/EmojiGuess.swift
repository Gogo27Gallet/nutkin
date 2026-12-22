import Foundation

/// Emoji proposé d'après le nom d'une playlist (EmojiGuess.kt) : « Mangas à lire » → 📚.
public enum EmojiGuess {
    private static let rules: [([String], String)] = [
        (["recette", "recipe", "cuisine", "cuisiner", "cook", "receta", "ricetta", "plat", "diner", "dinner"], "🍝"),
        (["pate", "pasta", "carbonara"], "🍝"),
        (["pizza", "pizzeria"], "🍕"),
        (["burger"], "🍔"),
        (["steak", "viande", "meat", "bbq", "barbecue", "grill"], "🥩"),
        (["sushi", "japon", "japan", "ramen"], "🍣"),
        (["taco", "mexic"], "🌮"),
        (["dessert", "gateau", "cake", "patisserie", "sucre", "sweet", "cookie"], "🍰"),
        (["boulangerie", "bakery", "pain", "bread", "viennoiserie"], "🥐"),
        (["brunch", "petit dej", "breakfast"], "🥞"),
        (["cafe", "coffee", "coffeeshop"], "☕"),
        (["the", "tea", "matcha"], "🍵"),
        (["vin", "wine", "cave", "apero", "aperitif"], "🍷"),
        (["cocktail", "bar", "biere", "beer", "soiree", "party", "fete"], "🍸"),
        (["resto", "restaurant", "table", "food", "manger", "eat", "adresse"], "🍽️"),
        (["healthy", "salade", "salad", "vegan", "vege"], "🥗"),
        (["courses", "grocery", "epicerie", "marche"], "🛒"),
        (["voyage", "travel", "trip", "vacances", "holiday", "escapade", "viaje", "viaggio", "week end", "weekend", "roadtrip", "road trip"], "🧳"),
        (["plage", "beach", "mer", "ile", "island", "playa", "spiaggia"], "🏖️"),
        (["montagne", "mountain", "rando", "hike", "hiking", "trek", "ski"], "🏔️"),
        (["camping", "van", "vanlife"], "🏕️"),
        (["hotel", "airbnb", "logement"], "🏨"),
        (["paris", "london", "londres", "rome", "new york", "tokyo", "lisbonne", "barcelone", "ville", "city"], "🏙️"),
        (["musee", "museum", "expo", "exposition", "galerie"], "🖼️"),
        (["parc", "park", "jardin", "garden", "nature"], "🌿"),
        (["poster", "affiche", "cadre", "tableau", "art", "peinture", "painting", "illustration", "print"], "🖼️"),
        (["deco", "decoration", "maison", "home", "interieur", "interior", "appart", "salon", "chambre"], "🏠"),
        (["plante", "plant"], "🪴"),
        (["diy", "bricolage", "craft", "tuto", "tutorial"], "🛠️"),
        (["dessin", "drawing", "design", "graphisme", "logo"], "🎨"),
        (["photo", "photography", "appareil"], "📸"),
        (["tricot", "couture", "knit", "sewing", "crochet"], "🧶"),
        (["mode", "fashion", "tenue", "outfit", "look", "style", "vetement", "fringue", "dressing"], "👗"),
        (["sneaker", "basket", "chaussure", "shoe"], "👟"),
        (["beaute", "beauty", "maquillage", "makeup", "skincare", "soin"], "💄"),
        (["cheveux", "hair", "coiffure"], "💇"),
        (["bijou", "jewelry", "montre", "watch"], "💍"),
        (["sport", "muscu", "gym", "workout", "fitness", "training", "entrainement", "seance"], "💪"),
        (["course", "running", "run", "marathon", "footing"], "🏃"),
        (["yoga", "pilates", "meditation", "stretching"], "🧘"),
        (["velo", "bike", "cycling"], "🚴"),
        (["foot", "football", "soccer"], "⚽"),
        (["basket", "nba"], "🏀"),
        (["tennis", "padel"], "🎾"),
        (["surf", "natation", "swim", "piscine"], "🏄"),
        (["sante", "health", "bien etre", "wellness"], "🌿"),
        (["film", "movie", "cinema", "serie", "series", "netflix", "watch", "regarder", "action"], "🎬"),
        (["manga", "anime", "bd", "comic"], "📚"),
        (["livre", "book", "lecture", "lire", "read", "roman"], "📚"),
        (["musique", "music", "playlist", "chanson", "song", "concert", "festival"], "🎵"),
        (["podcast"], "🎙️"),
        (["jeu", "game", "gaming", "jeux video", "playstation", "nintendo"], "🎮"),
        (["humour", "drole", "funny", "meme", "lol"], "😂"),
        (["citation", "quote", "inspiration", "motivation"], "💡"),
        (["idee", "idea", "astuce", "tips", "hack", "conseil"], "💡"),
        (["apprendre", "learn", "cours", "etude", "study", "ecole", "school", "langue"], "🎓"),
        (["science", "espace", "space", "astro"], "🔭"),
        (["histoire", "history"], "🏛️"),
        (["cadeau", "gift", "noel", "christmas", "anniversaire", "birthday", "wishlist", "envie"], "🎁"),
        (["shopping", "achat", "acheter", "buy", "produit", "product"], "🛍️"),
        (["bebe", "baby", "enfant", "kid", "famille", "family", "parent"], "👶"),
        (["chien", "dog", "chat", "cat", "animal", "animaux", "pet"], "🐶"),
        (["mariage", "wedding"], "💍"),
        (["amour", "love", "couple", "date"], "❤️"),
        (["argent", "money", "finance", "invest", "budget", "crypto", "bourse"], "💰"),
        (["travail", "work", "boulot", "business", "startup", "entrepreneur", "productivite", "productivity"], "💼"),
        (["tech", "app", "code", "dev", "ia", "ai", "logiciel", "software"], "💻"),
        (["voiture", "car", "auto", "moto"], "🚗"),
        (["todo", "a faire", "projet", "project"], "✅"),
        (["plus tard", "later", "a voir", "watchlist"], "🔖"),
    ]

    public static func forName(_ name: String) -> String? {
        let folded = TextFold.fold(name)
        if folded.isEmpty { return nil }
        let words = folded.split(separator: " ").map(String.init)
        for (keys, emoji) in rules where keys.contains(where: { $0.contains(" ") && " \(folded) ".contains(" \($0) ") }) { return emoji }
        for w in words where w.count >= 2 {
            for (keys, emoji) in rules {
                var single = w
                if single.hasSuffix("s") { single.removeLast() }
                if single.hasSuffix("x") { single.removeLast() }
                if keys.contains(where: { k in !k.contains(" ") && (w == k || single == k || (k.count >= 4 && w.hasPrefix(k)) || (w.count >= 5 && k.hasPrefix(w))) }) { return emoji }
            }
        }
        return nil
    }
}

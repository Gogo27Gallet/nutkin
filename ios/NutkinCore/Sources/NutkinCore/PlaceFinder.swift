import Foundation

/// Un lieu repéré dans une vidéo, avant d'être situé sur la carte.
public struct FoundPlace: Equatable, Sendable {
    public var name: String
    public var address: String
    public var lat: Double?
    public var lon: Double?
    /// Ville, région ou pays (et non un lieu précis).
    public var isArea: Bool
    public var isCountry: Bool
    public var confidence: Float
    /// La ville (sinon le pays) citée dans le même texte : pour chercher au bon endroit.
    public var context: Place?
    public var contextIsCountry: Bool
    public var emoji: String
    var position: Int
}

/// Tous les lieux d'une vidéo (légende et paroles), par règles. Porté de PlaceExtraction.kt (Android).
public enum PlaceFinder {
    /// `poi` : le lieu donné par TikTok. `transcript` : voir `Transcript`.
    public static func all(_ text: String, gazetteer gaz: Gazetteer?, poi: Place? = nil, author: String? = nil, transcript: String = "") -> [FoundPlace] {
        Engine(gaz: gaz).extract(text, poi: poi, author: author, transcript: transcript)
    }

    /// Ceux à garder d'office : les lieux précis assez sûrs ; les villes seulement s'il n'y a aucun lieu précis.
    public static func selected(_ found: [FoundPlace], max: Int = 15) -> [FoundPlace] {
        let venues = found.filter { !$0.isArea && $0.confidence >= 0.5 }.count
        let hasCity = found.contains { $0.isArea && !$0.isCountry && $0.confidence >= 0.5 }
        return Array(found.filter { c in
            if !c.isArea { return c.confidence >= 0.5 }
            if venues > 0 || c.confidence < 0.5 { return false }
            return !(c.isCountry && hasCity)
        }.prefix(max))
    }
}

private enum Kind: Equatable { case venue, area }
private enum Cat: Equatable { case other, city, country, region, monument, museum, nature, attraction, viewpoint }
private enum Source: Equatable { case poi, marker, list, mention, gazetteer, hashtag }
private enum SegType { case pin, label, numbered, bullet, emojiLine, text }

private struct Segment { let text: String; let start: Int; let line: Int; let type: SegType; let label: String }

private struct Raw {
    var name: String
    var start: Int
    var end: Int
    var line: Int
    var source: Source
    var confidence: Float
    var kind: Kind = .venue
    var address = ""
    var lat: Double? = nil
    var lon: Double? = nil
    var category: Cat = .other
    var context: Gazetteer.Hit? = nil
    var fromHandle = false
}

private struct Engine {
    let gaz: Gazetteer?

    // MARK: - expressions

    static let emoji = #"[\x{1F000}-\x{1FAFF}\x{2600}-\x{27BF}\x{2B00}-\x{2BFF}\x{2190}-\x{21FF}\x{2300}-\x{23FF}\x{3030}\x{303D}\x{3297}\x{3299}\x{FE0F}\x{200D}\x{20E3}]"#
    static let emojiRun = Rx("(?:\(emoji))+")
    static let leadingJunk = Rx("^(?:\(emoji)|[\\s\\-–—•*·▪◦●►▶➤→✔☑:.)\\]#])+")
    static let pin = Rx(##"(?:\x{1F4CD}|\x{1F4CC}|\x{1F5FA}\x{FE0F}?)"##)
    static let keycap = Rx(##"(?:[0-9]\x{FE0F}?\x{20E3}|\x{1F51F})"##)
    static let circled = Rx(##"[\x{2460}-\x{2473}\x{24F5}-\x{24FE}\x{2776}-\x{2793}]"##)
    static let inlineNumber = Rx(##"(?<=^|\s)#?(\d{1,2})[.)]\s+(?=\S)"##)
    static let label = Rx(##"(?i)(?<![\p{L}])(adresse|address|addr|lieu|localisation|location|where|où|direcci[oó]n|indirizzo|endere[cç]o|morada|ubicaci[oó]n|dove|donde|dónde|onde)\s*[:：]\s*"##)
    static let numberedStart = Rx(##"(?i)^\s*(?:(?:#|n°|nº|no\.\s?)?\d{1,2}\s*(?:[.)\]/]|[-–—:]\s)|#\d{1,2}\s+|[0-9]\x{FE0F}?\x{20E3}|\x{1F51F}|[\x{2460}-\x{2473}\x{24F5}-\x{24FE}\x{2776}-\x{2793}]|(?:spot|stop|top|day|jour|étape|etape|d[ií]a|giorno|adresse|address|place|lieu|n°)\s*#?\d{1,2}\s*[:.)\-–—])\s*"##)
    static let bulletStart = Rx(##"^\s*[-–—•*·▪◦●►▶➤→✔☑✓]\s*"##)
    static let emojiStart = Rx("^\\s*(?:\(emoji))+\\s*")
    static let longNote = Rx(##"\(([^()]{2,160})\)"##)
    static let mention = Rx(##"(?<![\w@.])@([A-Za-z0-9_.]{3,30})"##)
    static let paren = Rx(##"\(([^()]{2,60})\)"##)
    static let separators = Rx(##"\s+[–—-]\s+|\s*[:：|/]\s+|,\s*|\s+[•·]\s+|\s*…\s*|\s+\+\s+"##)
    static let connectors = Rx(##"(?i)\s+(chez|at|@|à|in|en|em|bei|dans)\s+"##)
    static let leadingVerb = Rx(##"(?i)^(?:visit(?:ez|er)?|go to|aller (?:à|au|aux)|see|voir|try|tester|goûter|gouter|explore[rz]?|découvr(?:ir|ez)|decouvr(?:ir|ez)|check out|book|réserve[rz]?|eat at|manger (?:à|au|chez)|drink at|stay at)\s+(?:the\s+|le\s+|la\s+|les\s+)?"##)
    static let quantity = Rx(##"(?i)(?:^|\s)\d+(?:[.,/]\d+)?\s?(?:g|gr|grammes?|grams?|kg|mg|ml|cl|dl|l|litres?|liters?|oz|lbs?|cups?|tasses?|c\.|cs|cc|càs|càc|cas|cac|tbsp|tsp|cuill\p{L}*|pinc\p{L}*|pinch|sachets?|tranches?|slices?|gousses?|cloves?|min|mins|minutes?|h|heures?|hours?|°c?|€|\$|£|km|m|k|x|pcs?|pièces?|oeufs?|œufs?|eggs?)(?=\s|$|[,.;)])"##)
    static let addressRe = Rx(##"(?i)(?:\d{1,4}\s*(?:bis|ter)?,?\s+(?:rue|avenue|av\.?|bd|boulevard|place|pl\.?|chemin|impasse|quai|allée|allee|cours|route|via|viale|piazza|piazzale|vicolo|largo|corso|calle|carrer|avinguda|avenida|av|plaza|paseo|rua|travessa|praça|praca|street|st\.?|road|rd\.?|lane|blvd)\b)|(?:\b(?:rue|avenue|boulevard|via|viale|piazza|vicolo|corso|calle|carrer|avenida|plaza|paseo|rua|travessa|praça|largo)\s+[\p{L}'’ .-]{2,40}\s*,?\s*\d{1,4}\b)|(?:\b\p{L}[\p{L}-]*(?:straße|strasse|str\.|platz|weg|gasse|laan|straat|gatan|gade|vej)\s*\d{1,4}\b)|(?-i:\b\d{4,5}\s+\p{Lu}\p{L}+)"##)

    static let placeCue = Rx(##"\b(restaurants?|restos?|restau|bars?|cafes?|coffee ?shops?|spots?|adresses?|places? to (?:eat|visit|go|stay|see)|where to (?:eat|go|stay|drink)|endroits?|lieux|ou manger|ou boire|a faire|a visiter|a tester|a voir|things to do|must (?:visit|see|try)|hidden gems?|pepites?|food ?guide|guide|itinerary|itineraire|travel|voyage|trip|road ?trip|viaje|viaggio|viagem|donde comer|dove mangiare|onde comer|lugares|sitios|posti|locali|brunch|rooftops?|hotels?|plages?|beaches|playas?|praias?|spiagge?|musees?|museums?|visit|visiter|eat|eats|manger|comer|mangiare|best (?:food|pizza|pasta|coffee|brunch|burger|ramen|sushi|tacos|croissant)|meilleure?s? (?:adresses?|restos?|pizzas?|cafes?|brunchs?|bars?)|pizzerias?|trattorias?|bakeries|boulangeries|patisseries|gelaterias?|weekend|week end|vacances|holiday|vacation|vacaciones|vacanze|ferias|foodie|foodtok|traveltok|bucket ?list|bonnes tables|tables)\b"##)
    static let recipeCue = Rx(##"\b(ingredients?|ingredientes|ingredienti|recette|recettes|recipe|recipes|receta|ricetta|receita|preparation|preparacion|preparazione|modo de preparo|etapes?|steps?|instructions|prechauffer|prechauffez|preheat|four a|au four|oven|melanger|melangez|mix|fouetter|whisk|cuire|bake|cuisson|cuillere|tbsp|tsp|pincee|tutorial|tuto|routine|workout|exercices?|reps|series|sets)\b"##)
    static let venueWord = Rx(##"\b(restaurant|restaurante|ristorante|resto|cafe|caffe|coffee|bar|pub|bistro|bistrot|brasserie|trattoria|osteria|pizzeria|taqueria|cantine|cantina|taverna|tasca|tasquinha|cerveceria|cervejaria|enoteca|vineria|gelateria|pasticceria|panificio|forno|boulangerie|patisserie|bakery|panaderia|padaria|pastelaria|confeitaria|hotel|hostel|auberge|riad|albergo|pousada|musee|museum|museo|museu|galerie|gallery|plage|beach|playa|praia|spiaggia|parc|park|parque|parco|jardin|garden|jardim|giardino|market|marche|mercado|mercato|rooftop|club|spa|hammam|eglise|church|cathedrale|cathedral|basilique|basilica|palais|palace|palazzo|chateau|castle|castillo|castelo|castello|tower|torre|pont|bridge|ponte|piazza|plaza|praca|miradouro|mirador|belvedere|viewpoint|lac|lake|lago|cascade|waterfall|cascata|mont|monte|ile|isla|ilha|isola|sushi|ramen|burger|kitchen|cuisine|deli|grill|steakhouse|izakaya|bodega|chiringuito|shop|store|boutique|epicerie|cave|tea ?room|salon de the|cinema|theatre|teatro|opera|gare|station|aeroport|airport)\b"##)
    static let venueCue = Rx(##"\b(restaurants?|restos?|restau|bars?|cafes?|coffee|trattorias?|pizzerias?|brunch|eat|eats|manger|comer|mangiare|food|foodie|hotels?|spots?|adresses?|rooftops?|chez|steak ?house|steaks?|burgers?|pizzas?|sushi|ramen|bakery|boulangerie|patisserie|bistrots?|bistros?|brasserie|tacos|diner|dinner|lunch|dejeuner)\b"##)
    static let venueType = Rx(##"\b(steak ?house|pizzeria|trattoria|osteria|bistrot|bistro|brasserie|boulangerie|bakery|patisserie|ramen|izakaya|taqueria|rooftop|cafe|coffee shop|sushi bar|wine bar|cocktail bar)\b"##)
    static let markerNoise = Rx(##"\b(indirizzi|adresses|addresses|direcciones|enderecos|seguimi|seguici|follow|abonne|abonnez|suivez|segui me|curiosit\w*|in bio|en bio|comment(?:e|ez)?|ecco tutti|here are|voici les|link)\b"##)
    static let inlineStreet = Rx(##"(?i)\s*[,–—-]?\s+((?:via|viale|piazza|piazzale|vicolo|largo|corso|lungotevere|rue|avenue|boulevard|bd|calle|carrer|avenida|plaza|paseo|rua|travessa|praça)\s+[\p{L}'’. ]{2,45}?\s*,?\s*\d{1,4}(?:\s?/\s?[A-Za-z])?|\d{1,4},?\s+(?:rue|avenue|boulevard)\s+[\p{L}'’ ]{2,45})(?![\p{L}\d])"##)
    static let spokenCue = Rx(##"(?i)(?<![\p{L}])(?:(?:first|second|third|fourth|fifth|sixth|seventh|next|then|final)(?: up| one| spot| stop| place)?(?: on (?:the|my|our|this) list)?(?: is| we have| we've got)|(?:first|next) up(?: is| we have)?|up next(?: is| we have)?|on the list(?:,)? (?:is|we have)|number (?:one|two|three|four|five|six|seven|eight|nine|ten|\d{1,2})(?:,)?(?: is| we have)?|last but not least(?:,)?(?: we have| is| there's)?|(?:go|head|run|walk)(?: over| straight)? to|make sure (?:you |to )?(?:visit|try|go to)|check out|(?:have|need) to (?:try|visit|go to)|called|(?:place|spot|restaurant|favou?rite)(?: [^.!?]{0,50}?)? is|c'est chez|direction|allez (?:chez|à|au)|rendez-vous (?:chez|à)|on commence (?:par|avec|chez)|on finit (?:par|avec|chez)|(?:premi(?:er|ère)|deuxième|troisième|quatrième|cinquième|dernier|dernière)(?: adresse| spot| resto| lieu)?(?:,| c'est| il y a| on a)|(?:ensuite|puis|enfin)(?:,)?(?: c'est| il y a| on a| on va chez| direction| chez)|numéro (?:un|deux|trois|quatre|cinq|\d{1,2})(?:,)?(?: c'est)?|qui s'appelle|appelée?|chez|andiamo (?:da|al|alla)|vai da|si chiama|chiamat[oa]|se llama|vayan a)(?![\p{L}])[\s,:]*"##)
    static let namingCue = Rx(##"(?i)(called|on the list|s'appelle|si chiama|se llama)"##)
    static let spokenLocated = Rx(##"(\p{Lu}[\p{L}'’&-]*(?: [\p{Lu}\d][\p{L}\d'’&-]*){0,4}) is (?:located|situated)"##)
    static let spokenVenue = Rx(##"(?<![\p{L}])((?:[Tt]rattoria|[Oo]steria|[Pp]izzeria|[Rr]istorante|[Gg]elateria|[Bb]rasserie|[Bb]istrot?|[Bb]oulangerie|[Pp]âtisserie|[Cc]af[ée]|[Rr]estaurant)(?: (?:da|di|del|della|de la|chez|le|la|Le|La))? \p{Lu}[\p{L}'’-]*(?: [\p{Lu}\d][\p{L}\d'’-]*){0,3})"##)
    static let nameToken = Rx(##"[\p{L}\p{N}][\p{L}\p{N}'’&-]*"##)
    static let article = Rx("^(?:the|a|an) ")
    static let spaces = Rx(##"\s+"##)
    static let lines = Rx("[^\\n\\r]+")
    static let dots = Rx(##"(?<=\s|^)[•▪◦●►▶➤✔☑✓](?=\s)"##)
    static let markerParts = Rx(##"\s*,\s*|\s+[–—-]\s+|\s*/\s*"##)
    static let spaceAt = Rx(##"\s@"##)
    static let inlineHandles = Rx(##"\s@[A-Za-z0-9_.]+"##)
    static let lastWord = Rx(##"([\p{L}&]+)\W*$"##)
    static let camel = Rx(##"(?<=\p{Ll})(?=\p{Lu})"##)
    static let kindWords = Rx(##"\b(pizzeria|restaurant|ristorante|gelateria|trattoria|osteria|cafe|caffe|bar|bistrot|bistro|brasserie)\b"##)

    static func words(_ s: String) -> Set<String> { Set(s.split(separator: " ").map(String.init)) }
    static let creatorWords = words("food foodie foodies eat eats eating travel travels traveler guide guides blog blogger life vlog tv tips best top spots explore explorer diaries daily with and by the my mes les le la")
    static let nameParticles = words("de del della dei degli di da do dos das du des la le les el los las al alla allo il lo of y e et l d san st aux au sur sous")
    static let particles = words("de del dela della delle dei degli di da do dos das du des la le les el los las al all alla allo il lo of the and y e i et a au aux on en sur sous von van der den het und zum zur am im con per na no nas nos em d l by & n o san st ste s bis dal dalla sul sulla")
    static let stopFirst = words("step etape ingredients ingredient bonus tip tips astuce astuces conseil conseils total prix price budget note nb ps info infos horaires hours open ouvert ferme closed menu reservation booking instagram tiktok youtube link lien code promo pro part partie chapitre episode saison season intro outro conclusion verdict avis review rating transport logement metro bus taxi uber parking duree duration distance difficulte difficulty temps cost cout tarif entree entry ticket tickets book buy bring avoid take get use wear dont always never add mix stir cook bake cut pour let serve preheat heat whisk combine put remove ajouter ajoutez melanger melangez faire faites mettre mettez cuire couper coupez verser versez laisser laissez prechauffer prechauffez servir servez reserver reservez evitez eviter prendre prenez acheter achetez pensez oubliez toujours jamais aucun pas not no si if when quand for avec with sans without je j on nous we i you tu vous il elle they ils my mon ma mes our nos notre your ton ta tes votre vos this these ce cette ces ici here there la-bas very tres trop super really vraiment so go come viens venez allez va aller best meilleur meilleurs meilleure meilleures mejor mejores migliore migliori melhor melhores top must favorite favourite prefere preferes follow abonne abonnez like share partage comment commente save enregistre")
    static let generic = words("pizza pizzas pasta pates carbonara cacio pepe amatriciana gricia tiramisu gelato gelati glace glaces brunch breakfast lunch dinner diner dejeuner petit dessert desserts coffee cafe croissant croissants burger burgers sushi ramen tacos taco cocktail cocktails wine vin vins beer biere bieres view views vue sunset sunrise coucher lever soleil food starter plat plats main mains drinks boissons apero aperitivo supplì suppli caffe pastel pasteis nata flan churros paella tapas pintxos gyros kebab falafel bagel bagels donut donuts cookie cookies cake cakes matcha latte espresso cappuccino chocolat chocolate pain bread fromage cheese salade salad soupe soup steak frites fries poulet chicken boeuf beef poisson fish noodles dumplings dim sum bao pho poke bowl smoothie juice jus the tea et and or ou y e plus more bonus free gratuit gratis cheap pas cher chere expensive romantic romantique cosy cozy local locals hidden gem gems pepite secret nice good great amazing incroyable parfait perfect delicious delicieux trop bon bonne bons bonnes top wow omg yum miam")
    static let notNames = words("i the a an this that these those it its he she we you they my your our their so and or but if also then next first last here there very really just after before with from about like some over best most each every because one two three italian roman french japanese american english spanish google tiktok instagram youtube netflix monday tuesday wednesday thursday friday saturday sunday january february march april may june july august september october november december le la les un une des ce cette ces on nous vous tu je il elle ici vraiment super tres pour avec dans chez moi toi lui eux quoi tout bien questo questa uno una esto esta")
    static let blockedHandles = words("tiktok instagram capcut youtube tiktokfood foodtok tiktoktravel traveltok tiktokfr reels netflix spotify airbnb booking tripadvisor thefork lafourchette ubereats deliveroo googlemaps gmail")
    static let peopleBefore = words("with avec by par feat ft cc merci thanks thx credit credits credito video music musique son song w x follow suivez suis abonne abonnez tag tague taguez moi me ig insta tiktok grazie gracias obrigado obrigada con com")
    static let atBefore = words("chez at a au aux en in da na no em bei dans")
    static let andWords = words("et and y e & ou or o und")

    // MARK: - outils

    private func norm(_ s: String) -> String { Gazetteer.normalize(s) }

    private func clean(_ s: String) -> String {
        var t = Self.spaces.replacing(s, with: " ").trimmingCharacters(in: .whitespaces)
        t = t.trimmingCharacters(in: CharacterSet(charactersIn: "\"'«»“”‘’*_~`"))
        while let l = t.last, ".,;:!?-–— …(/".contains(l) { t.removeLast() }
        while let f = t.first, ".,;:!?-–— )/".contains(f) { t.removeFirst() }
        return t.trimmingCharacters(in: CharacterSet(charactersIn: "\"'«»“”* "))
    }

    private func tokens(_ s: String) -> [String] { Self.spaces.split(s).filter { !$0.isEmpty } }

    /// Mots en minuscules qui ne sont pas des particules.
    private func lowerWords(_ s: String) -> Int {
        tokens(s).filter { t in
            guard let first = t.first(where: \.isLetter), first.isLowercase else { return false }
            return !Self.particles.contains(String(norm(t).prefix { $0 != " " }))
        }.count
    }

    private func isAllGeneric(_ s: String) -> Bool {
        let w = norm(s).split(separator: " ").map(String.init)
        return !w.isEmpty && w.allSatisfy { Self.generic.contains($0) || Self.particles.contains($0) || $0.allSatisfy(\.isNumber) }
    }

    private func looksLikeAddress(_ s: String) -> Bool { Self.addressRe.contains(s) }

    private func isNameLike(_ raw: String, _ venueHint: Bool) -> Bool {
        let s = clean(raw)
        if s.u16 < 2 || s.u16 > 48 { return false }
        if s.filter(\.isLetter).count < 2 { return false }
        let w = tokens(s)
        if w.count > 6 || s.first?.isNumber == true || Self.quantity.contains(s) || s.hasSuffix("?") { return false }
        let f = norm(s)
        if Self.stopFirst.contains(String(f.prefix { $0 != " " })) { return false }
        if !s.contains(where: { $0.isUppercase || $0.isLowercase }) { return s.u16 <= 25 }
        if !w.contains(where: { $0.first(where: \.isLetter)?.isUppercase == true }) { return false }
        if w.first?.first(where: \.isLetter)?.isLowercase == true, !Self.particles.contains(norm(w[0])) { return false }
        let allow = venueHint || Self.venueWord.contains(f) ? 1 : 0
        return lowerWords(s) <= allow
    }

    private func emoji(_ name: String, _ hint: String, _ cat: Cat, _ kind: Kind) -> String {
        switch cat {
        case .city: return "🏙️"
        case .country: return "🌍"
        case .region: return "🗺️"
        case .museum: return "🏛️"
        case .monument: return "🗼"
        case .nature: return "🥾"
        case .viewpoint: return "🌄"
        case .attraction: return "🎡"
        case .other: break
        }
        let table: [(String, String)] = [
            (#"\b(gelat\w*|glaces?|ice cream)\b"#, "🍦"), (#"\b(boulangerie|bakery|patisserie|pasticceria|panificio|croissants?)\b"#, "🥐"),
            (#"\b(cafe|caffe|coffee)\b"#, "☕"), (#"\b(bar|cocktails?|pub|enoteca|rooftop)\b"#, "🍸"), (#"\b(hotel|hostel|riad)\b"#, "🏨"),
            (#"\b(plage|beach|playa|praia|spiaggia)\b"#, "🏖️"), (#"\b(parc|park|parco|jardin|garden)\b"#, "🌳"),
            (#"\b(restaurants?|restos?|ristorante|ristoranti|trattoria|osteria|pizzeria|pizza|brasserie|bistrot?|food|eat|manger|burger|sushi|ramen)\b"#, "🍽️"),
        ]
        // le nom d'abord, puis ce dont parle la vidéo
        for text in [norm(name), hint] {
            if let hit = table.first(where: { Rx($0.0).contains(text) }) { return hit.1 }
        }
        return "📍"
    }

    // MARK: - dictionnaire

    static let landmarks: [String: Cat] = [
        "tour eiffel": .monument, "louvre": .museum, "colisee": .monument, "sagrada familia": .monument, "machu picchu": .monument,
        "grand canyon": .nature, "mont saint michel": .monument, "versailles": .monument, "disneyland paris": .attraction,
        "santa luzia": .viewpoint, "yosemite": .nature, "dolomites": .nature, "etretat": .nature, "cinque terre": .nature, "lac de come": .nature,
        "trastevere": .city, "montmartre": .city, "le marais": .city, "alfama": .city, "belem": .city, "brooklyn": .city, "manhattan": .city,
        "hollywood": .city, "chamonix": .city, "annecy": .city, "biarritz": .city, "oia": .city,
    ]
    static let venueLandmarks: Set<String> = ["tour eiffel", "louvre", "colisee", "sagrada familia", "machu picchu", "mont saint michel", "versailles", "disneyland paris", "santa luzia"]

    private func classify(_ kind: String, _ display: String) -> (Kind, Cat) {
        if kind == Gazetteer.city { return (.area, .city) }
        if kind == Gazetteer.country { return (.area, .country) }
        let k = norm(display)
        return (Self.venueLandmarks.contains(k) ? .venue : .area, Self.landmarks[k] ?? .region)
    }

    private func areaInfo(_ name: String) -> (kind: Kind, category: Cat, place: Place)? {
        guard let gaz, let p = gaz.lookup(name), let k = gaz.kind(of: name) else { return nil }
        let c = classify(k, p.name)
        return (c.0, c.1, p)
    }

    private func areaHit(_ name: String, _ pos: Int) -> Gazetteer.Hit? {
        guard let gaz, let p = gaz.lookup(name), let k = gaz.kind(of: name) else { return nil }
        return Gazetteer.Hit(place: p, kind: k, start: pos, end: pos, hashtag: false, cued: true)
    }

    // MARK: - entrée

    func extract(_ text: String, poi: Place?, author: String?, transcript: String) -> [FoundPlace] {
        let timed = Transcript.parse(transcript)
        let screen = timed.filter { $0.seconds < 0 }.map(\.text)
        let src = ([text] + screen).filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }.joined(separator: "\n")
        let spoken = timed.filter { $0.seconds >= 0 }.map(\.text).joined(separator: "\n")
        let folded = norm((src + "\n" + spoken).replacingOccurrences(of: "#", with: " "))
        var raws: [Raw] = []

        if let p = poi, !p.name.isEmpty {
            let info = areaInfo(p.name)
            raws.append(Raw(name: p.name.trimmingCharacters(in: .whitespaces), start: -1, end: -1, line: -1, source: .poi, confidence: 0.95,
                            kind: info?.kind ?? .venue, lat: p.lat, lon: p.lon, category: info?.category ?? .other))
        }
        if src.isEmpty && spoken.isEmpty { return finish(raws, [], folded) }

        let spokenAt = src.u16 + 1
        let areaHits = gaz?.findAll(src, affixes: true, strict: true) ?? []
        let spokenAreas = (spoken.isEmpty ? [] : gaz?.findAll(spoken, affixes: true, strict: true) ?? [])
            .filter { h in !areaHits.contains { $0.place.name == h.place.name } }
            .map { h -> Gazetteer.Hit in
                var x = h; x.start += spokenAt; x.end += spokenAt; x.hashtag = false
                return x
            }
        let hasPlaceCue = Self.placeCue.contains(folded)
        let isRecipe = Self.recipeCue.contains(folded) || Self.quantity.all(src).count >= 3

        let segments = segments(src)
        let emojiLines = segments.filter { $0.type == .emojiLine }.count
        let listLike = segments.filter { $0.type == .numbered || $0.type == .bullet }.count
        var lastItem = -1
        var spans: [Range<Int>] = []

        for seg in segments {
            switch seg.type {
            case .pin, .label:
                let value = markerValue(seg.text)
                if value.u16 < 2 || !value.contains(where: \.isLetter) { continue }
                let prev: Raw? = lastItem >= 0 && lastItem < raws.count ? raws[lastItem] : nil
                let sameOrNext = prev.map { $0.source != .poi && (0...1).contains(seg.line - $0.line) } ?? false
                let addressLabel = seg.type == .label && ["adr", "addr", "direc", "indir", "ender", "morada"].contains { seg.label.lowercased().hasPrefix($0) }
                let asArea = areaInfo(value)
                if var p = prev, sameOrNext, p.address.isEmpty, p.kind == .venue,
                   looksLikeAddress(value) || addressLabel || (p.source == .list && (seg.line == p.line || asArea?.kind == .area)) {
                    if asArea?.kind == .area, !looksLikeAddress(value) { p.context = p.context ?? areaHit(value, seg.start) }
                    else { p.address = String(value.prefix(120)) }
                    raws[lastItem] = p
                    spans.append(span(seg))
                    continue
                }
                if let r = parseMarker(value, seg) {
                    raws.append(r); lastItem = raws.count - 1
                    if r.kind == .venue { spans.append(span(seg)) }
                }
            case .numbered, .bullet, .emojiLine:
                if seg.type == .emojiLine && emojiLines < 2 { continue }
                if seg.type == .bullet && listLike < 2 && !hasPlaceCue { continue }
                guard let item = parseItem(seg, hasPlaceCue, isRecipe, areaHits) else { continue }
                raws.append(item); lastItem = raws.count - 1
                spans.append(span(seg))
            case .text:
                break
            }
        }

        if !isRecipe && hasPlaceCue {
            for (r, range) in notedList(src) { raws.append(r); spans.append(range) }
        }
        if !isRecipe && (hasPlaceCue || Self.venueCue.contains(folded)) { raws += spokenPlaces(spoken, spokenAt) }

        // @comptes cités comme adresses
        if Self.venueCue.contains(folded) || hasPlaceCue {
            var prevCued = false
            var prevEnd = -10
            for m in Self.mention.all(src) {
                var handle = m.group(1)
                while let l = handle.last, "._".contains(l) { handle.removeLast() }
                if Self.blockedHandles.contains(handle.lowercased()) { prevCued = false; continue }
                let before = src.sub(max(0, m.start - 24), m.start)
                let prevWord = Self.lastWord.find(before).map { norm($0.group(1)) } ?? ""
                let pinned = Self.pin.contains(String(before.suffix(4)))
                let trimmed = before.trimmingCharacters(in: .whitespaces)
                if Self.peopleBefore.contains(prevWord) || trimmed.hasSuffix("📸") || trimmed.hasSuffix("🎥") { prevCued = false; continue }
                let chained = (Self.andWords.contains(prevWord) || trimmed.hasSuffix(",")) && prevCued && m.start - prevEnd < 30
                let cued = pinned || Self.atBefore.contains(prevWord) || chained
                guard let h = handleName(handle) else { continue }
                let inList = spans.contains { $0.contains(m.start) }
                raws.append(Raw(name: h.name, start: m.start, end: m.end, line: lineOf(src, m.start), source: .mention,
                                confidence: inList ? 0.35 : cued ? 0.55 : 0.3, context: h.city.flatMap { areaHit($0, m.start) }, fromHandle: true))
                prevCued = cued
                prevEnd = m.end
            }
        }

        if let r = authorVenue(author, src, folded, raws) { raws.append(r) }

        for h in areaHits + spokenAreas where !spans.contains(where: { $0.contains(h.start) }) {
            var conf: Float = h.hashtag ? 0.6 : h.cued ? 0.75 : 0.65
            conf -= (h.isCountry ? 0.05 : 0) + (isRecipe ? 0.2 : 0)
            let c = classify(h.kind, h.place.name)
            raws.append(Raw(name: h.place.name, start: h.start, end: h.end, line: lineOf(src, min(h.start, src.u16)),
                            source: h.hashtag ? .hashtag : .gazetteer, confidence: conf, kind: c.0, lat: h.place.lat, lon: h.place.lon, category: c.1))
        }
        return finish(raws, (areaHits + spokenAreas).filter { h in !spans.contains { $0.contains(h.start) } }, folded)
    }

    // MARK: - découpage

    private func segments(_ src: String) -> [Segment] {
        var out: [Segment] = []
        var lineNo = 0
        for lm in Self.lines.all(src) {
            let line = lm.value
            let base = lm.start
            var cuts: Set<Int> = [0]
            for rx in [Self.keycap, Self.circled, Self.pin, Self.label] { for m in rx.all(line) { cuts.insert(m.start) } }
            // « 1. A 2. B 3. C » sur une seule ligne : seulement si les numéros se suivent
            let nums = Self.inlineNumber.all(line)
            if nums.count >= 2, var expected = Int(nums[0].group(1)) {
                var seq: [Int] = []
                for n in nums where Int(n.group(1)) == expected { seq.append(n.start); expected += 1 }
                if seq.count >= 2 { cuts.formUnion(seq) }
            }
            let dots = Self.dots.all(line)
            if dots.count >= 2 { cuts.formUnion(dots.map(\.start)) }
            let points = cuts.sorted()
            for (i, c) in points.enumerated() {
                let end = i + 1 < points.count ? points[i + 1] : line.u16
                let piece = line.sub(c, end)
                let text = String(piece.drop(while: \.isWhitespace))
                if text.isEmpty { continue }
                let start = base + c + piece.u16 - text.u16
                let lab = Self.label.find(text).flatMap { $0.start == 0 ? $0 : nil }
                let type: SegType = Self.pin.find(text)?.start == 0 ? .pin
                    : lab != nil ? .label
                    : Self.numberedStart.contains(text) ? .numbered
                    : Self.bulletStart.contains(text) ? .bullet
                    : c == 0 && Self.emojiStart.contains(text) ? .emojiLine : .text
                out.append(Segment(text: text, start: start, line: lineNo, type: type, label: lab?.group(1) ?? ""))
            }
            lineNo += 1
        }
        return out
    }

    private func span(_ seg: Segment) -> Range<Int> {
        let cut = (seg.text as NSString).range(of: "#").location
        return seg.start..<(seg.start + (cut == NSNotFound ? seg.text.u16 : cut))
    }

    private func lineOf(_ src: String, _ pos: Int) -> Int { pos <= 0 ? 0 : src.sub(0, min(pos, src.u16)).filter { $0 == "\n" }.count }

    private func markerValue(_ seg: String) -> String {
        var v = Self.pin.replacingFirst(seg)
        if let m = Self.label.find(v), m.start == 0 { v = v.sub(from: m.end) }
        while let f = v.first, " :：-–\u{FE0F}".contains(f) { v.removeFirst() }
        let ns = v as NSString
        let cuts = [ns.range(of: "#").location, ns.range(of: "|").location, ns.range(of: "•").location,
                    Self.emojiRun.find(v)?.start ?? NSNotFound, Self.spaceAt.find(v)?.start ?? NSNotFound].filter { $0 != NSNotFound }
        if let cut = cuts.min() { v = v.sub(0, cut) }
        return clean(v)
    }

    // MARK: - repères

    private func splitStreet(_ body: String) -> (name: String, street: String)? {
        guard let m = Self.inlineStreet.find(body) else { return nil }
        let name = clean(body.sub(0, m.start))
        guard (2...48).contains(name.u16), name.filter(\.isLetter).count >= 2, name.first?.isLowercase != true else { return nil }
        return (name, clean(m.group(1)))
    }

    private func parseMarker(_ value: String, _ seg: Segment) -> Raw? {
        let end = seg.start + seg.text.u16
        func areaRaw(_ name: String, _ info: (kind: Kind, category: Cat, place: Place)) -> Raw {
            var address = ""
            if name != info.place.name, let c = name.firstIndex(of: ",") { address = String(name[name.index(after: c)...]).trimmingCharacters(in: .whitespaces) }
            return Raw(name: info.place.name, start: seg.start, end: end, line: seg.line, source: .marker, confidence: 0.9, kind: info.kind,
                       address: address, lat: info.place.lat, lon: info.place.lon, category: info.category)
        }
        let parts = Self.markerParts.split(value).map(clean).filter { !$0.isEmpty }
        guard let first = parts.first else { return nil }
        if let whole = areaInfo(value) { return areaRaw(value, whole) }
        if Self.markerNoise.contains(norm(value)) { return nil }
        if let s = splitStreet(value) {
            return Raw(name: s.name, start: seg.start, end: end, line: seg.line, source: .marker, confidence: 0.85, address: String(s.street.prefix(120)))
        }
        // « Nannarella (Trastevere) » : la note n'est pas le nom
        if let m = Self.paren.find(value) {
            let name = clean(value.sub(0, m.start))
            if name.u16 >= 2, name.first != "@", lowerWords(name) < 4 {
                let inside = clean(m.group(1))
                return Raw(name: String(name.prefix(60)), start: seg.start, end: end, line: seg.line, source: .marker, confidence: 0.85,
                           address: looksLikeAddress(inside) ? inside : "", context: areaHit(inside, seg.start))
            }
        }
        if looksLikeAddress(value) {
            return Raw(name: String(value.prefix(120)), start: seg.start, end: end, line: seg.line, source: .marker, confidence: 0.8, address: String(value.prefix(120)))
        }
        if let a = areaInfo(first), parts.dropFirst().allSatisfy({ areaInfo($0) != nil }) { return areaRaw(first, a) }
        if first.hasPrefix("@") {
            guard let h = handleName(String(first.dropFirst())) else { return nil }
            return Raw(name: h.name, start: seg.start, end: end, line: seg.line, source: .marker, confidence: 0.75,
                       context: h.city.flatMap { areaHit($0, seg.start) }, fromHandle: true)
        }
        if lowerWords(first) >= 4 || first.u16 > 70 || first.split(separator: " ").count > 8 { return nil }
        let rest = Array(parts.dropFirst())
        let ctx = rest.lazy.compactMap { areaHit($0, seg.start) }.first
        let address = String(rest.filter { gaz?.lookup($0) == nil }.joined(separator: ", ").prefix(120))
        return Raw(name: first, start: seg.start, end: end, line: seg.line, source: .marker,
                   confidence: first.first?.isLowercase == true ? 0.6 : 0.85, address: rest.isEmpty ? "" : address, context: ctx)
    }

    // MARK: - éléments de liste

    private func parseItem(_ seg: Segment, _ hasPlaceCue: Bool, _ isRecipe: Bool, _ areaHits: [Gazetteer.Hit]) -> Raw? {
        let end = seg.start + seg.text.u16
        var body = seg.type == .numbered ? Self.numberedStart.replacingFirst(seg.text)
            : seg.type == .bullet ? Self.bulletStart.replacingFirst(seg.text) : seg.text
        body = Self.leadingJunk.replacingFirst(body)
        if let i = body.firstIndex(of: "#") { body = String(body[..<i]) }
        body = body.trimmingCharacters(in: .whitespacesAndNewlines)
        if body.isEmpty { return nil }

        // « Eden Via Carlo Gherardini 107 (Giustiniana) » : une rue suit le nom, c'est bien une adresse
        if !isRecipe, let s = splitStreet(body) {
            let note = Self.paren.find(body).map { clean($0.group(1)) }.flatMap { $0.u16 <= 30 && lowerWords($0) == 0 ? $0 : nil }
            var name = s.name
            while name.hasSuffix("(") { name.removeLast() }
            return Raw(name: name.trimmingCharacters(in: .whitespaces), start: seg.start, end: end, line: seg.line, source: .list, confidence: 0.85,
                       address: String([s.street, note].compactMap { $0 }.joined(separator: ", ").prefix(120)))
        }

        let hasVenueWord = Self.venueWord.contains(norm(body))
        if !(hasPlaceCue || hasVenueWord || areaHits.contains { !$0.isCountry }) { return nil }

        if body.hasPrefix("@") {
            guard let handle = Self.mention.find(body)?.group(1), let h = handleName(handle) else { return nil }
            let conf = score(0.5, hasPlaceCue, isRecipe, hasVenueWord, !areaHits.isEmpty, h.name)
            if conf < 0.4 { return nil }
            return Raw(name: h.name, start: seg.start, end: end, line: seg.line, source: .list, confidence: conf,
                       context: h.city.flatMap { areaHit($0, seg.start) }, fromHandle: true)
        }
        body = Self.inlineHandles.replacing(body, with: " ")

        var address = ""
        var ctxName: String?
        body = Self.spaces.replacing(Self.emojiRun.replacing(body, with: " – "), with: " ").trimmingCharacters(in: .whitespaces)
        if let m = Self.paren.find(body) {
            let inside = clean(m.group(1))
            if gaz?.lookup(inside) != nil { ctxName = inside }
            else if looksLikeAddress(inside) || (inside.first?.isUppercase == true && lowerWords(inside) == 0) { address = inside }
            body = Self.spaces.replacing(body.sub(0, m.start) + " " + body.sub(from: m.end), with: " ").trimmingCharacters(in: .whitespaces)
        }

        // connecteurs : « Carbonara chez Mimi », « Two Sizes in Trastevere »
        if let m = Self.connectors.find(body) {
            let before = clean(body.sub(0, m.start))
            let after = clean(Self.separators.split(body.sub(from: m.end)).first ?? "")
            let conn = m.group(1).lowercased()
            if gaz?.lookup(after) != nil, !before.isEmpty || isNameLike(before, Self.venueWord.contains(norm(before))) {
                ctxName = after; body = before
            } else if isNameLike(before, false), !isAllGeneric(before) {
                if address.isEmpty, isNameLike(after, true) { address = after }
                body = before
            } else if isNameLike(after, true), conn == "chez" || conn == "at" || conn == "@" || !isNameLike(before, true) {
                body = after
            }
        }

        let parts = Self.separators.split(body).map(clean).filter { !$0.isEmpty }
        var name: String?
        var nameIdx = -1
        for (i, p0) in parts.enumerated() {
            let p = clean(Self.leadingVerb.replacingFirst(p0))
            if p.isEmpty { continue }
            if i < parts.count - 1, name == nil, areaInfo(p)?.kind == .area { ctxName = ctxName ?? p; continue }
            if isNameLike(p, hasVenueWord), !isAllGeneric(p) { name = p; nameIdx = i; break }
            if i >= 2 { break }
        }
        guard let name else { return nil }
        if nameIdx + 1 < parts.count {
            let next = parts[nameIdx + 1]
            if address.isEmpty && looksLikeAddress(next) { address = next }
            else if ctxName == nil && gaz?.lookup(next) != nil { ctxName = next }
        }

        if let info = areaInfo(name) {
            let area = info.kind == .area
            return Raw(name: info.place.name, start: seg.start, end: end, line: seg.line, source: .list, confidence: isRecipe ? (area ? 0.4 : 0.3) : 0.8,
                       kind: info.kind, address: area ? "" : address, lat: info.place.lat, lon: info.place.lon, category: info.category)
        }

        let base: Float = seg.type == .emojiLine ? 0.4 : seg.type == .bullet ? 0.42 : 0.45
        let conf = score(base, hasPlaceCue, isRecipe, Self.venueWord.contains(norm(name)) || hasVenueWord, !areaHits.isEmpty, name)
        if conf < 0.4 { return nil }
        return Raw(name: name, start: seg.start, end: end, line: seg.line, source: .list, confidence: conf, address: address,
                   context: ctxName.flatMap { areaHit($0, seg.start) })
    }

    private func score(_ base: Float, _ cue: Bool, _ recipe: Bool, _ venue: Bool, _ area: Bool, _ name: String) -> Float {
        var c = base
        if cue { c += 0.2 }
        if area { c += 0.1 }
        if venue { c += 0.15 }
        if recipe && !venue { c -= 0.5 }
        if name.split(separator: " ").count >= 5 { c -= 0.1 }
        return min(max(c, 0), 0.9)
    }

    // MARK: - ce qui est dit

    /// Le nom qui suit une amorce : des mots en majuscules (et leurs particules), jusqu'à la ponctuation.
    private func spokenName(_ text: String, _ from: Int, _ lowercaseAllowed: Bool) -> String? {
        var i = from
        if let m = Self.article.find(text.sub(i, min(text.u16, i + 4))) { i += m.range.length }
        var words: [String] = []
        while words.count < 6, let m = Self.nameToken.find(text, from: i) {
            let between = text.sub(i, m.start)
            if !between.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || (!words.isEmpty && between.contains("\n")) { break }
            let w = m.value
            let folded = norm(w)
            let capital = w.first?.isUppercase == true
            let ok: Bool
            if words.isEmpty {
                ok = (capital && !Self.notNames.contains(folded))
                    || (lowercaseAllowed && w.u16 >= 4 && w.first?.isLowercase == true && !Self.notNames.contains(folded) && !Self.stopFirst.contains(folded) && !Self.generic.contains(folded))
            } else {
                let next = Self.nameToken.find(text, from: m.end)?.value.first
                ok = capital || w.first?.isNumber == true || (Self.nameParticles.contains(folded) && (next?.isUppercase == true || next?.isNumber == true))
            }
            if !ok || (capital && !words.isEmpty && ["i", "it", "they", "we", "you", "the", "this"].contains(folded)) { break }
            words.append(w)
            i = m.end
        }
        while let l = words.last, l.first?.isLowercase == true, Self.nameParticles.contains(norm(l)) { words.removeLast() }
        if words.isEmpty { return nil }
        let joined = words.joined(separator: " ")
        return joined.prefix(1).uppercased() + joined.dropFirst()
    }

    private func spokenPlaces(_ spoken: String, _ offset: Int) -> [Raw] {
        var found: [Raw] = []
        func add(_ name: String?, _ at: Int, _ confidence: Float) {
            guard let n = name.map(clean), (3...48).contains(n.u16), !isAllGeneric(n), !Self.notNames.contains(norm(n)) else { return }
            if areaInfo(n)?.kind == .area { return }
            found.append(Raw(name: n, start: offset + at, end: offset + at + n.u16, line: -2, source: .list, confidence: confidence))
        }
        for m in Self.spokenCue.all(spoken) { add(spokenName(spoken, m.end, Self.namingCue.contains(m.value)), m.end, 0.7) }
        for m in Self.spokenLocated.all(spoken) where !Self.notNames.contains(norm(String(m.group(1).prefix { $0 != " " }))) { add(m.group(1), m.start, 0.7) }
        for m in Self.spokenVenue.all(spoken) { add(m.group(1).prefix(1).uppercased() + m.group(1).dropFirst(), m.start, 0.65) }
        return found.enumerated().sorted { ($0.element.start, $0.offset) < ($1.element.start, $1.offset) }.map(\.element)
    }

    /// « Da Enzo (arriver tôt) Roma Sparita (réserver) Casa Manco (au marché) » : des noms suivis chacun d'une note.
    private func notedList(_ src: String) -> [(Raw, Range<Int>)] {
        var out: [(Raw, Range<Int>)] = []
        var lineNo = -1
        for lm in Self.lines.all(src) {
            lineNo += 1
            let line = lm.value
            if Self.keycap.contains(line) || Self.circled.contains(line) || Self.pin.contains(line) || Self.inlineStreet.contains(line) { continue }
            let notes = Self.longNote.all(line)
            if notes.count < 3 { continue }
            var prevEnd = 0
            for note in notes {
                var before = line.sub(prevEnd, note.start)
                let start = prevEnd
                prevEnd = note.end
                let ns = before as NSString
                let punct = ns.rangeOfCharacter(from: CharacterSet(charactersIn: ".!?:…"), options: .backwards)
                let cut = max(punct.location == NSNotFound ? 0 : punct.location + 1, Self.emojiRun.all(before).last?.end ?? 0)
                before = before.sub(from: cut).trimmingCharacters(in: .whitespaces)
                if before.isEmpty { continue }
                let w = tokens(before)
                var fromHandle = false
                let name: String
                if let last = w.last, last.hasPrefix("@") {
                    fromHandle = true
                    var h = String(last.dropFirst())
                    while let l = h.last, "._".contains(l) { h.removeLast() }
                    guard let n = handleName(h)?.name else { continue }
                    name = n
                } else {
                    var tail: [String] = []
                    for word in w.reversed() {
                        guard word.first?.isUppercase == true || word.first?.isNumber == true || Self.nameParticles.contains(norm(word)) else { break }
                        tail.insert(word, at: 0)
                    }
                    while tail.first?.first?.isLowercase == true { tail.removeFirst() }
                    if tail.isEmpty || (tail.count > 2 && tail.allSatisfy { $0 == $0.uppercased() }) { continue }
                    name = tail.joined(separator: " ")
                }
                if !(3...48).contains(name.u16) || isAllGeneric(name) || areaInfo(name) != nil { continue }
                let inside = clean(note.group(1))
                let context = areaHit(inside, lm.start + start)
                let found = (line as NSString).range(of: before, range: NSRange(location: start, length: line.u16 - start)).location
                let pos = lm.start + (found == NSNotFound ? start : found)
                out.append((Raw(name: name, start: pos, end: pos + name.u16, line: lineNo, source: .list, confidence: 0.75, context: context, fromHandle: fromHandle),
                            pos..<(lm.start + note.end)))
            }
        }
        return out
    }

    // MARK: - comptes

    private func authorVenue(_ author: String?, _ src: String, _ folded: String, _ raws: [Raw]) -> Raw? {
        guard var handle = author?.trimmingCharacters(in: .whitespaces) else { return nil }
        if handle.hasPrefix("@") { handle.removeFirst() }
        handle = handle.replacingOccurrences(of: " ", with: "_")
        if !(3...40).contains(handle.u16) || Self.blockedHandles.contains(handle.lowercased()) || !Self.venueCue.contains(folded) { return nil }
        if raws.contains(where: { $0.kind == .venue && $0.confidence >= 0.5 }) { return nil }
        guard let h = handleName(handle), let city = h.city else { return nil }
        let w = norm(h.name).split(separator: " ").map(String.init)
        if w.isEmpty || w.count > 3 || w.contains(where: Self.creatorWords.contains) { return nil }
        let type = Self.venueType.find(folded).map { $0.value.replacingOccurrences(of: " ", with: "") }.flatMap { w.contains($0) ? nil : $0 }
        let full = type.map { h.name + " " + $0.prefix(1).uppercased() + $0.dropFirst() } ?? h.name
        let at = (norm(src) as NSString).range(of: norm(city)).location
        return Raw(name: full, start: -1, end: -1, line: -1, source: .mention, confidence: 0.62,
                   context: areaHit(city, at == NSNotFound ? 0 : at), fromHandle: true)
    }

    private func handleName(_ handle: String) -> (name: String, city: String?)? {
        let parts = handle.split(whereSeparator: { $0 == "_" || $0 == "." }).flatMap { Self.camel.split(String($0)) }
            .filter { !$0.isEmpty && !$0.allSatisfy(\.isNumber) }
        if parts.isEmpty { return nil }
        let drop: Set<String> = ["official", "officiel", "oficial", "ufficiale", "officialpage", "fr", "it", "es", "pt", "uk", "us", "the"]
        var w = parts.filter { !drop.contains($0.lowercased()) }
        var city: String?
        if w.count >= 2, let k = gaz?.kind(of: w[w.count - 1]), k == Gazetteer.city || k == Gazetteer.country {
            city = w.removeLast()
        }
        let name = w.map { $0.prefix(1).uppercased() + $0.dropFirst() }.joined(separator: " ")
        return name.filter(\.isLetter).count < 3 ? nil : (name, city)
    }

    // MARK: - fusion

    private func key(_ name: String) -> String { norm(name).replacingOccurrences(of: " ", with: "") }

    private func sameKey(_ a: String, _ b: String) -> Bool {
        if a == b { return true }
        let (short, long) = a.u16 <= b.u16 ? (a, b) : (b, a)
        return short.u16 >= 5 && long.hasPrefix(short)
    }

    /// Le même lieu dit ou écrit autrement : sans son genre (« Emma » / « Emma Pizzeria »), ou à une lettre près.
    private func samePlace(_ a: String, _ b: String) -> Bool {
        let x = Self.kindWords.replacing(norm(a), with: "").replacingOccurrences(of: " ", with: "")
        let y = Self.kindWords.replacing(norm(b), with: "").replacingOccurrences(of: " ", with: "")
        if x.u16 >= 4 && x == y { return true }
        let shortest = min(x.u16, y.u16)
        let slack = shortest >= 11 ? 2 : 1
        return shortest >= 7 && FuzzySearch.distance(x, y, max: slack) <= slack
    }

    private func finish(_ raws: [Raw], _ areaHits: [Gazetteer.Hit], _ folded: String) -> [FoundPlace] {
        let sorted = raws.enumerated().sorted { ($0.element.start, $0.offset) < ($1.element.start, $1.offset) }.map(\.element)
        var merged: [Raw] = []
        for r in sorted {
            let k = key(r.name)
            if k.u16 < 2 { continue }
            guard let i = merged.firstIndex(where: { sameKey(key($0.name), k) || samePlace($0.name, r.name) }) else { merged.append(r); continue }
            var a = merged[i]
            let fixed = a.source == .poi
            let takeOther = !fixed && a.fromHandle && !r.fromHandle
            if takeOther { a.name = r.name }
            var conf = max(a.confidence, r.confidence)
            if a.source != r.source { conf = min(0.95, conf + 0.05) }
            a.confidence = conf
            if a.address.isEmpty { a.address = r.address }
            if a.lat == nil, r.lat != nil { a.kind = r.kind }
            if a.lat == nil { a.lat = r.lat; a.lon = r.lon }
            if a.category == .other { a.category = r.category }
            a.context = a.context ?? r.context
            a.fromHandle = a.fromHandle && r.fromHandle
            if takeOther { a.source = r.source }
            merged[i] = a
        }

        let cityHits = areaHits.filter { !$0.isCountry } + merged.filter { $0.kind == .area && $0.category != .country && $0.lat != nil }
            .map { Gazetteer.Hit(place: Place(name: $0.name, lat: $0.lat!, lon: $0.lon!), kind: Gazetteer.city, start: $0.start, end: $0.end, hashtag: false, cued: false) }
        let cities = cityHits.sorted { $0.start < $1.start }
        let countries = areaHits.filter(\.isCountry).sorted { $0.start < $1.start }
        func nearest(_ list: [Gazetteer.Hit], _ pos: Int) -> Gazetteer.Hit? { list.last { $0.start < pos } ?? list.first }

        return merged.filter { $0.confidence >= 0.3 }.prefix(20).map { r in
            let ctx: Gazetteer.Hit? = r.kind == .venue ? r.context ?? nearest(cities, r.start) ?? nearest(countries, r.start)
                : r.context.flatMap { norm($0.place.name) != norm(r.name) ? $0 : nil }
            let cat: Cat = r.category != .other ? r.category : r.kind == .area ? .city : .other
            return FoundPlace(name: r.name, address: r.address, lat: r.lat, lon: r.lon, isArea: r.kind == .area, isCountry: cat == .country,
                              confidence: r.confidence, context: ctx.flatMap { key($0.place.name) != key(r.name) ? $0.place : nil },
                              contextIsCountry: ctx?.isCountry == true, emoji: emoji(r.name, folded, cat, r.kind), position: r.start)
        }
    }
}

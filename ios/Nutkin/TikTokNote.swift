import SwiftUI

/// La note de TikTok (Simple Icons, CC0, le même tracé qu'Android) : signale la plateforme, sans affiliation.
private struct TikTokNote: Shape {
    func path(in rect: CGRect) -> Path {
        let k = min(rect.width, rect.height) / 24
        func pt(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: rect.minX + x * k, y: rect.minY + y * k) }
        var p = Path()
        p.move(to: pt(12.525, 0.020))
        p.addCurve(to: pt(16.435, 0.000), control1: pt(13.835, 0.000), control2: pt(15.135, 0.010))
        p.addCurve(to: pt(18.185, 4.170), control1: pt(16.515, 1.530), control2: pt(17.065, 3.090))
        p.addCurve(to: pt(22.425, 5.960), control1: pt(19.305, 5.280), control2: pt(20.885, 5.790))
        p.addLine(to: pt(22.425, 9.990))
        p.addCurve(to: pt(18.225, 9.020), control1: pt(20.985, 9.940), control2: pt(19.535, 9.640))
        p.addCurve(to: pt(16.605, 8.090), control1: pt(17.655, 8.760), control2: pt(17.125, 8.430))
        p.addCurve(to: pt(16.585, 16.840), control1: pt(16.595, 11.010), control2: pt(16.615, 13.930))
        p.addCurve(to: pt(15.235, 20.780), control1: pt(16.505, 18.240), control2: pt(16.045, 19.630))
        p.addCurve(to: pt(9.325, 23.990), control1: pt(13.925, 22.700), control2: pt(11.655, 23.950))
        p.addCurve(to: pt(5.245, 22.960), control1: pt(7.895, 24.070), control2: pt(6.465, 23.680))
        p.addCurve(to: pt(1.595, 17.250), control1: pt(3.225, 21.770), control2: pt(1.805, 19.590))
        p.addCurve(to: pt(1.585, 15.760), control1: pt(1.575, 16.750), control2: pt(1.565, 16.250))
        p.addCurve(to: pt(4.165, 10.800), control1: pt(1.765, 13.860), control2: pt(2.705, 12.040))
        p.addCurve(to: pt(10.315, 9.080), control1: pt(5.825, 9.360), control2: pt(8.145, 8.670))
        p.addCurve(to: pt(10.275, 13.520), control1: pt(10.335, 10.560), control2: pt(10.275, 12.040))
        p.addCurve(to: pt(7.255, 13.890), control1: pt(9.285, 13.200), control2: pt(8.125, 13.290))
        p.addCurve(to: pt(5.895, 15.640), control1: pt(6.625, 14.300), control2: pt(6.145, 14.930))
        p.addCurve(to: pt(5.755, 17.250), control1: pt(5.685, 16.150), control2: pt(5.745, 16.710))
        p.addCurve(to: pt(9.255, 20.120), control1: pt(5.995, 18.890), control2: pt(7.575, 20.270))
        p.addCurve(to: pt(12.025, 18.510), control1: pt(10.375, 20.110), control2: pt(11.445, 19.460))
        p.addCurve(to: pt(12.435, 17.450), control1: pt(12.215, 18.180), control2: pt(12.425, 17.840))
        p.addCurve(to: pt(12.505, 12.090), control1: pt(12.535, 15.660), control2: pt(12.495, 13.880))
        p.addCurve(to: pt(12.525, 0.020), control1: pt(12.515, 8.060), control2: pt(12.495, 4.040))
        p.closeSubpath()
        return p
    }
}

/// Comme l'icône de TikTok : la note blanche et ses deux reflets décalés, cyan et rouge, sur fond noir.
struct TikTokGlyph: View {
    var size: CGFloat

    var body: some View {
        let o = size * 0.035
        ZStack {
            TikTokNote().fill(Color(red: 0.15, green: 0.96, blue: 0.93)).offset(x: -o, y: -o)
            TikTokNote().fill(Color(red: 1, green: 0.17, blue: 0.33)).offset(x: o, y: o)
            TikTokNote().fill(.white)
        }
        .frame(width: size * 0.56, height: size * 0.56)
        .frame(width: size, height: size)
        .background(.black, in: .rect(cornerRadius: size * 0.26))
        .accessibilityLabel("TikTok")
    }
}

// Draws the DMG window: an arrow from the app to Applications, in CineXDR's lime on its ink.
// Run: swift tools/dmg/background.swift <out.tiff>   (1x + 2x)
import AppKit

let size = NSSize(width: 540, height: 340)
let out = CommandLine.arguments.count > 1 ? CommandLine.arguments[1] : "dmg-background.tiff"

func render(scale: CGFloat) -> NSBitmapImageRep {
    let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: Int(size.width * scale), pixelsHigh: Int(size.height * scale),
                               bitsPerSample: 8, samplesPerPixel: 4, hasAlpha: true, isPlanar: false,
                               colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
    rep.size = size
    NSGraphicsContext.saveGraphicsState()
    NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)

    NSColor(calibratedWhite: 0.96, alpha: 1).setFill()
    NSRect(origin: .zero, size: size).fill()

    // Icons are centred at y=150 from the top (Finder); AppKit counts from the bottom.
    let y = size.height - 150
    let green = NSColor(srgbRed: 0x4E / 255.0, green: 0x7A / 255.0, blue: 0x00 / 255.0, alpha: 1)   // CineXDR lime, deep, for a light ground
    green.setStroke()
    let arrow = NSBezierPath()
    arrow.move(to: NSPoint(x: 216, y: y)); arrow.line(to: NSPoint(x: 306, y: y))
    arrow.lineWidth = 4; arrow.lineCapStyle = .round
    arrow.stroke()
    let head = NSBezierPath()
    head.move(to: NSPoint(x: 294, y: y + 12)); head.line(to: NSPoint(x: 312, y: y)); head.line(to: NSPoint(x: 294, y: y - 12))
    head.lineWidth = 4; head.lineCapStyle = .round; head.lineJoinStyle = .round
    head.stroke()

    // The name, as the brand draws it, across the top.
    if let logo = NSImage(contentsOfFile: "brand/logo-on-light.svg") {
        let h: CGFloat = 34; let w = logo.size.width / logo.size.height * h
        logo.draw(in: NSRect(x: (size.width - w) / 2, y: size.height - 30 - h, width: w, height: h))
    }

    let text = "Drag to Applications to install" as NSString
    let attrs: [NSAttributedString.Key: Any] = [.font: NSFont.systemFont(ofSize: 14, weight: .medium), .foregroundColor: NSColor(calibratedWhite: 0.45, alpha: 1)]
    let t = text.size(withAttributes: attrs)
    text.draw(at: NSPoint(x: (size.width - t.width) / 2, y: 48), withAttributes: attrs)

    NSGraphicsContext.restoreGraphicsState()
    return rep
}

let tiff = NSBitmapImageRep.tiffRepresentationOfImageReps(in: [render(scale: 1), render(scale: 2)], using: .lzw, factor: 0)!
try! tiff.write(to: URL(fileURLWithPath: out))
print("Wrote \(out)")

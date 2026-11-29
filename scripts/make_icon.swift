// Draws the 1024x1024 app icon (opaque, as the App Store requires). Run: swift scripts/make_icon.swift
import AppKit
let s: CGFloat = 1024
let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: 1024, pixelsHigh: 1024, bitsPerSample: 8,
    samplesPerPixel: 3, hasAlpha: false, isPlanar: false, colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
NSGraphicsContext.saveGraphicsState()
NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
NSGradient(colors: [NSColor(red: 0.10, green: 0.42, blue: 0.85, alpha: 1), NSColor(red: 0.05, green: 0.20, blue: 0.50, alpha: 1)])!
    .draw(in: NSRect(x: 0, y: 0, width: s, height: s), angle: -90)
// A heart with a pulse line through it.
let heart = NSBezierPath()
heart.move(to: NSPoint(x: 512, y: 250))
heart.curve(to: NSPoint(x: 190, y: 600), controlPoint1: NSPoint(x: 300, y: 360), controlPoint2: NSPoint(x: 190, y: 480))
heart.curve(to: NSPoint(x: 512, y: 700), controlPoint1: NSPoint(x: 190, y: 760), controlPoint2: NSPoint(x: 420, y: 800))
heart.curve(to: NSPoint(x: 834, y: 600), controlPoint1: NSPoint(x: 604, y: 800), controlPoint2: NSPoint(x: 834, y: 760))
heart.curve(to: NSPoint(x: 512, y: 250), controlPoint1: NSPoint(x: 834, y: 480), controlPoint2: NSPoint(x: 724, y: 360))
NSColor.white.setFill(); heart.fill()
let pulse = NSBezierPath()
pulse.lineWidth = 36; pulse.lineCapStyle = .round; pulse.lineJoinStyle = .round
pulse.move(to: NSPoint(x: 250, y: 520)); pulse.line(to: NSPoint(x: 420, y: 520)); pulse.line(to: NSPoint(x: 480, y: 640))
pulse.line(to: NSPoint(x: 560, y: 400)); pulse.line(to: NSPoint(x: 620, y: 520)); pulse.line(to: NSPoint(x: 774, y: 520))
NSColor(red: 0.10, green: 0.42, blue: 0.85, alpha: 1).setStroke(); pulse.stroke()
NSGraphicsContext.restoreGraphicsState()
try! rep.representation(using: .png, properties: [:])!
    .write(to: URL(fileURLWithPath: "Sources/Assets.xcassets/AppIcon.appiconset/icon-1024.png"))

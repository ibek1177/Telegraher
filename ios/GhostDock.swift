
// Telegraher iOS. This private type is added separately to both list modules.
private final class TelegraherDock: UIButton {
    private let prefs = UserDefaults.standard
    private weak var snow: CAEmitterLayer?
    private var archive: (() -> Void)?
    private var panel: ((UIAlertController) -> Void)?
    private var originalCenter = CGPoint.zero
    private var active: Bool { prefs.bool(forKey: "ibek.ghost.active") }

    static func install(on host: UIView, archive: @escaping () -> Void, panel: @escaping (UIAlertController) -> Void) {
        let button = host.subviews.compactMap { $0 as? TelegraherDock }.first ?? TelegraherDock(frame: CGRect(x: max(8, host.bounds.width - 62), y: max(92, host.bounds.height - host.safeAreaInsets.bottom - 154), width: 46, height: 46))
        button.archive = archive
        button.panel = panel
        if button.superview == nil {
            button.autoresizingMask = [.flexibleLeftMargin, .flexibleTopMargin]
            button.layer.cornerRadius = 23
            button.layer.borderWidth = 1
            button.layer.borderColor = UIColor.white.withAlphaComponent(0.42).cgColor
            button.titleLabel?.font = .systemFont(ofSize: 23)
            button.setTitle("👻", for: .normal)
            button.addTarget(button, action: #selector(TelegraherDock.toggleMode), for: .touchUpInside)
            button.addGestureRecognizer(UILongPressGestureRecognizer(target: button, action: #selector(TelegraherDock.options(_:))))
            button.addGestureRecognizer(UIPanGestureRecognizer(target: button, action: #selector(TelegraherDock.drag(_:))))
            host.addSubview(button)
        }
        host.bringSubviewToFront(button)
        button.refresh()
    }

    @objc private func drag(_ gesture: UIPanGestureRecognizer) {
        guard let host = superview else { return }
        if gesture.state == .began { originalCenter = center }
        let delta = gesture.translation(in: host)
        center = CGPoint(x: max(25, min(host.bounds.width - 25, originalCenter.x + delta.x)),
                         y: max(host.safeAreaInsets.top + 26, min(host.bounds.height - host.safeAreaInsets.bottom - 78, originalCenter.y + delta.y)))
    }

    @objc private func toggleMode() {
        prefs.set(!active, forKey: "ibek.ghost.active")
        refresh()
    }

    @objc private func options(_ gesture: UILongPressGestureRecognizer) {
        guard gesture.state == .began else { return }
        let sheet = UIAlertController(title: "Telegraher · Ghost", message: "Настройки общие для аккаунтов. Изменение папок применяется после перезапуска. Режим не гарантирует невидимость.", preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: "Открыть архив", style: .default) { [weak self] _ in
            DispatchQueue.main.async { self?.archive?() }
        })
        for (key, title, initial) in [("typing", "Скрывать набор текста", true), ("presence", "Не отправлять статус онлайн", true), ("read", "Не отмечать при открытии", false), ("archive", "Скрывать архив в папках", true), ("snow", "Снег", false)] {
            let name = "ibek.ghost." + key
            let enabled = prefs.object(forKey: name) as? Bool ?? initial
            sheet.addAction(UIAlertAction(title: (enabled ? "✓  " : "○  ") + title, style: .default) { [weak self] _ in
                self?.prefs.set(!enabled, forKey: name)
                self?.refresh()
            })
        }
        sheet.addAction(UIAlertAction(title: "Закрыть", style: .cancel))
        sheet.popoverPresentationController?.sourceView = self
        sheet.popoverPresentationController?.sourceRect = bounds
        panel?(sheet)
    }

    private func refresh() {
        backgroundColor = active ? UIColor(red: 0.07, green: 0.55, blue: 0.95, alpha: 0.96) : UIColor(white: 0.22, alpha: 0.78)
        accessibilityLabel = "Режим призрака"
        accessibilityValue = active ? "Включён" : "Выключен"
        accessibilityHint = "Удерживайте для настройки и перехода в архив"
        snow?.removeFromSuperlayer()
        guard prefs.bool(forKey: "ibek.ghost.snow"), !UIAccessibility.isReduceMotionEnabled, let host = superview else { return }
        let particle = CAEmitterCell()
        particle.contents = UIGraphicsImageRenderer(size: CGSize(width: 7, height: 7)).image { ctx in
            ctx.cgContext.setFillColor(UIColor(red: 0.65, green: 0.85, blue: 1, alpha: 0.85).cgColor)
            ctx.cgContext.fillEllipse(in: CGRect(x: 0, y: 0, width: 7, height: 7))
        }.cgImage
        particle.scale = 0.23
        particle.scaleRange = 0.1
        particle.birthRate = 6
        particle.velocity = 67
        particle.velocityRange = 25
        particle.lifetime = 17
        particle.emissionLongitude = .pi / 2
        particle.emissionRange = 0.55
        let emitter = CAEmitterLayer()
        emitter.emitterPosition = CGPoint(x: host.bounds.midX, y: 0)
        emitter.emitterSize = CGSize(width: host.bounds.width, height: 1)
        emitter.emitterShape = .line
        emitter.emitterCells = [particle]
        host.layer.insertSublayer(emitter, below: layer)
        snow = emitter
    }
}

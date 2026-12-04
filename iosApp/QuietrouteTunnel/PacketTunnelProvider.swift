import NetworkExtension
import TunnelKitOpenVPNAppExtension

/// One extension, two modes: "vpn" runs OpenVPN (TunnelKit), "dns" runs [DnsTunnel].
final class PacketTunnelProvider: OpenVPNTunnelProvider {
    private var dns: DnsTunnel?

    override init() {
        super.init()
        dataCountInterval = 1000
    }

    private var providerConfiguration: [String: Any] {
        (protocolConfiguration as? NETunnelProviderProtocol)?.providerConfiguration ?? [:]
    }

    override func startTunnel(options: [String: NSObject]? = nil, completionHandler: @escaping (Error?) -> Void) {
        guard providerConfiguration["quietroute.mode"] as? String == "dns" else {
            super.startTunnel(options: options, completionHandler: completionHandler)
            return
        }
        let tunnel = DnsTunnel(provider: self, resolver: DnsTunnel.Resolver(providerConfiguration))
        dns = tunnel
        tunnel.start(completionHandler)
    }

    override func stopTunnel(with reason: NEProviderStopReason, completionHandler: @escaping () -> Void) {
        guard let tunnel = dns else {
            super.stopTunnel(with: reason, completionHandler: completionHandler)
            return
        }
        tunnel.stop()
        dns = nil
        completionHandler()
    }

    override func handleAppMessage(_ messageData: Data, completionHandler: ((Data?) -> Void)?) {
        if let tunnel = dns,
           let cfg = try? JSONSerialization.jsonObject(with: messageData) as? [String: Any] {
            tunnel.resolver = DnsTunnel.Resolver(cfg)
        }
        completionHandler?(nil)
    }
}

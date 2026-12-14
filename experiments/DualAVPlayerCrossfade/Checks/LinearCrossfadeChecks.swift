import Foundation
@main struct Checks {
    static func main() {
        let start = LinearCrossfade.gains(elapsed: 0, duration: 4, master: 1)
        precondition(start.0 == 1 && start.1 == 0)
        let half = LinearCrossfade.gains(elapsed: 2, duration: 4, master: 1)
        precondition(half.0 == 0.5 && half.1 == 0.5)
        let end = LinearCrossfade.gains(elapsed: 5, duration: 4, master: 0.8)
        precondition(end.0 == 0 && end.1 == 0.8)
        for step in 0...100 {
            let gain = LinearCrossfade.gains(elapsed: Double(step)/100, duration: 1, master: 1)
            precondition(abs(gain.0 + gain.1 - 1) < 0.00001)
        }
        let invalid = LinearCrossfade.gains(elapsed: .nan, duration: 1, master: 1)
        precondition(invalid.0 == 0 && invalid.1 == 0)
        print("Linear Android envelope checks passed")
    }
}

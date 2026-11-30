package com.metromind.sim;

/**
 * Passengers detrained from one stuck train, walking along the tunnel to a platform. They are no longer on board
 * (the train runs on empty when it can move again) and not yet waiting; they reach {@link #stationId} when
 * {@link #remainingSeconds} runs out.
 */
final class Evacuation {
    final String trainId;
    final String lineId;
    /** Platform the passengers walk to: the nearer of the two the train stopped between. */
    final String stationId;
    /** Walking passengers by destination station index. */
    final double[] passengers;
    final double total;
    double remainingSeconds;

    Evacuation(String trainId, String lineId, String stationId, double[] passengers, double remainingSeconds) {
        this.trainId = trainId;
        this.lineId = lineId;
        this.stationId = stationId;
        this.passengers = passengers.clone();
        this.total = StationState.sum(this.passengers);
        this.remainingSeconds = remainingSeconds;
    }

    Evacuation copy() {
        return new Evacuation(trainId, lineId, stationId, passengers, remainingSeconds);
    }
}

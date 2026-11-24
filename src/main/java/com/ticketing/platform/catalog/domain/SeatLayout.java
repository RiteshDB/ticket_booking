package com.ticketing.platform.catalog.domain;

import java.util.ArrayList;
import java.util.List;

public final class SeatLayout {
    private SeatLayout() {}

    public static void validateDimensions(int rows, int seatsPerRow) {
        if (rows < 1 || rows > 26 || seatsPerRow < 1 || seatsPerRow > 40
                || rows * seatsPerRow > 1000) {
            throw new InvalidLayoutException();
        }
    }

    public static List<Position> positions(int rows, int seatsPerRow) {
        validateDimensions(rows, seatsPerRow);
        List<Position> positions = new ArrayList<>(rows * seatsPerRow);
        for (int row = 0; row < rows; row++) {
            String label = String.valueOf((char) ('A' + row));
            for (int number = 1; number <= seatsPerRow; number++) {
                positions.add(new Position(label, number));
            }
        }
        return List.copyOf(positions);
    }

    public record Position(String rowLabel, int seatNumber) {}
}

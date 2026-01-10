package testplayer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

import battlecode.common.MapLocation;

public class RobotPlayerTest {

    @Test
    public void testSanity() {
        assertEquals(2, 1 + 1);
    }

    @Test
    public void testDistance() {
        MapLocation a = new MapLocation(0, 0);
        MapLocation b = new MapLocation(3, 4);
        assertEquals(4, RobotPlayer.distance(a, b)); // Chebyshev distance: max(3,4)=4
    }

    @Test
    public void testCompareDist() {
        MapLocation source = new MapLocation(0, 0);
        MapLocation a = new MapLocation(1, 1); // dist 1
        MapLocation b = new MapLocation(2, 2); // dist 2
        assertTrue(RobotPlayer.compareDist(source, a, b) < 0); // a closer than b
        assertTrue(RobotPlayer.compareDist(source, b, a) > 0); // b farther than a
    }

    @Test
    public void testSquareBorderPositions() {
        MapLocation center = new MapLocation(5, 5);
        var borders = RobotPlayer.squareBorderPositions(center, 1);
        assertEquals(8, borders.size()); // 8 border positions for radius 1
        assertTrue(borders.contains(new MapLocation(4, 4))); // top-left
        assertTrue(borders.contains(new MapLocation(5, 4))); // top
        assertTrue(borders.contains(new MapLocation(6, 4))); // top-right
        assertTrue(borders.contains(new MapLocation(4, 5))); // left
        assertTrue(borders.contains(new MapLocation(6, 5))); // right
        assertTrue(borders.contains(new MapLocation(4, 6))); // bottom-left
        assertTrue(borders.contains(new MapLocation(5, 6))); // bottom
        assertTrue(borders.contains(new MapLocation(6, 6))); // bottom-right
    }

    @Test
    public void testDistanceSame() {
        MapLocation a = new MapLocation(5, 5);
        assertEquals(0, RobotPlayer.distance(a, a));
    }

    @Test
    public void testCompareDistEqual() {
        MapLocation source = new MapLocation(0, 0);
        MapLocation a = new MapLocation(1, 1);
        MapLocation b = new MapLocation(1, 1);
        assertEquals(0, RobotPlayer.compareDist(source, a, b));
    }

    @Test
    public void testSquareBorderPositionsRadius0() {
        MapLocation center = new MapLocation(5, 5);
        var borders = RobotPlayer.squareBorderPositions(center, 0);
        assertEquals(0, borders.size());
    }

    @Test
    public void testSquareBorderPositionsRadius2() {
        MapLocation center = new MapLocation(5, 5);
        var borders = RobotPlayer.squareBorderPositions(center, 2);
        assertEquals(16, borders.size());
    }

    // Note: A_star tests would require mocking RobotController and game state, which is complex.
    // Consider using Battlecode's built-in testing or integration tests for full pathfinding validation.
}
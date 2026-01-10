package testplayer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;

import battlecode.common.Clock;
import battlecode.common.Direction;
import battlecode.common.GameActionException;
import battlecode.common.GameConstants;
import battlecode.common.MapInfo;
import battlecode.common.MapLocation;
import battlecode.common.Message;
import battlecode.common.RobotController;
import battlecode.common.RobotInfo;
import battlecode.common.Team;
import battlecode.common.UnitType;

/**
 * RobotPlayer is the class that describes your main robot strategy. The run()
 * method inside this class is like your main function: this is what we'll call
 * once your robot is created!
 */
public class RobotPlayer {

    /**
     * We will use this variable to count the number of turns this robot has
     * been alive. You can use static variables like this to save any
     * information you want. Keep in mind that even though these variables are
     * static, in Battlecode they aren't actually shared between your robots.
     */
    public static enum State {
        INITIALIZE,
        FIND_CHEESE,
        RETURN_TO_KING,
        BUILD_TRAPS,
        EXPLORE_AND_ATTACK,
        SPAWN_RATS,
        ATTACK_CAT,
        FLEE_FROM_CAT,
        CREATE_KING
    }

    public static enum SqueakType {
        INVALID,
        ENEMY_RAT_KING,
        KILLED_ENEMY_RAT_KING,
        ENEMY_COUNT,
        CHEESE_MINE,
        CAT_FOUND,
    }

    public static class Squeak {

        public SqueakType type;
        public int data;

        public Squeak(SqueakType type, int data) {
            this.type = type;
            this.data = data;
        }

        public int toInt() {
            // Squeak encoding:
            // First 4 bits: type
            // Next 28 bits: data
            int squeak = (this.type.ordinal() << 28) | (this.data & 0x0FFFFFFF);

            return squeak;
        }

        public static Squeak fromMessage(Message squeak) {
            int squeakInt = squeak.getBytes();
            int typeOrdinal = (squeakInt >> 28) & 0x0F;
            int data = squeakInt & 0x0FFFFFFF;

            SqueakType type = SqueakType.values()[typeOrdinal];
            return new Squeak(type, data);
        }

        public static Squeak fromLocation(SqueakType type, MapLocation loc) {
            int data = (loc.x << 14) | (loc.y);
            return new Squeak(type, data);
        }

        public MapLocation toMapLocation() {
            int x, y;
            x = (this.data >> 14) & 0x3FFF;
            y = this.data & 0x3FFF;
            return new MapLocation(x, y);
        }
    }

    public static class RatKingData {

        public int kingId;
        public MapLocation location;
        public int lastSeenTurn;

        public RatKingData(int kingId, MapLocation location, int lastSeenTurn) {
            this.kingId = kingId;
            this.location = location;
            this.lastSeenTurn = lastSeenTurn % 1024;
        }
    }

    // Common stuff
    static UnitType unitType = null;
    public static State currentState = State.INITIALIZE;
    public static int mapWidth = 1;
    public static int mapHeight = 1;
    public static Team myTeam = null;
    public static Team enemyTeam = null;
    public static int lastSeenTurn = -1;
    public static MapLocation catPos = null;
    public static int lastCatSeenTurn = -1;

    public static HashMap<MapLocation, MapInfo> knownMap = new HashMap<>();
    public static List<MapLocation> currentPath = new ArrayList<>();
    public static MapLocation currentTarget = null;

    // Global shared arrays
    public static HashMap<Integer, RatKingData> teamRatKings = new HashMap<>();
    public static HashMap<Integer, RatKingData> deadKings = new HashMap<>();
    public static List<MapLocation> cheeseMineLocations = new ArrayList<>();
    public static List<MapLocation> catLocations = new ArrayList<>();
    public static List<MapLocation> enemyRatKingLocations = new ArrayList<>();

    // Baby rat stuff
    public static MapLocation exploreTarget = null;
    public static int turnsSinceCarry = 0;
    public static MapLocation cheeseTarget = null;
    public static RatKingData futureKing = null;

    public static List<MapLocation> newCheeseMines = new ArrayList<>();
    public static List<MapLocation> newEnemyRatKings = new ArrayList<>();
    public static List<MapLocation> killedEnemyRatKings = new ArrayList<>();
    public static List<MapLocation> newCatLocations = new ArrayList<>();

    // King rat stuff
    public static MapLocation kingLocation = null;
    public static int ratsAlive = 0;
    public static int lastListenedTurn = -1;
    public static HashMap<Integer, Integer> lastSeenRat = new HashMap<>();

    // Progressive pathfinding state (for resuming across turns)
    public static PriorityQueue<MapLocation> savedFrontier = null;
    public static Map<MapLocation, MapLocation> savedCameFrom = null;
    public static Map<MapLocation, Integer> savedDepth = null;
    public static MapLocation savedTarget = null;
    public static boolean savedReversed = false;
    public static int savedIterations = 0;
    public static MapLocation savedStart = null;

    /**
     * A random number generator. We will use this RNG to make some random
     * moves. The Random class is provided by the java.util.Random import at the
     * top of this file. Here, we *seed* the RNG with a constant number (6147);
     * this makes sure we get the same sequence of numbers every time this code
     * is run. This is very useful for debugging!
     */
    static final Random rng = new Random(6147);

    /**
     * Array containing all the possible movement directions.
     */
    static final Direction[] directions = {
        Direction.NORTH,
        Direction.NORTHEAST,
        Direction.EAST,
        Direction.SOUTHEAST,
        Direction.SOUTH,
        Direction.SOUTHWEST,
        Direction.WEST,
        Direction.NORTHWEST,};

    static final Direction[] catLocDirections = {Direction.NORTH, Direction.EAST, Direction.NORTHEAST};

    /**
     * run() is the method that is called when a robot is instantiated in the
     * Battlecode world. It is like the main function for your robot. If this
     * method returns, the robot dies!
     *
     * @param rc The RobotController object. You use it to perform actions from
     * this robot, and to get information on its current status. Essentially
     * your portal to interacting with the world.
     *
     */
    @SuppressWarnings({"unused", "CallToPrintStackTrace"})
    public static void run(RobotController rc) throws GameActionException {

        unitType = rc.getType();
        myTeam = rc.getTeam();
        enemyTeam = myTeam.opponent();

        mapWidth = rc.getMapWidth();
        mapHeight = rc.getMapHeight();

        System.out.println("I'm alive: " + unitType.toString());

        while (true) {
            // This code runs during the entire lifespan of the robot, which is why it is in an infinite
            // loop. If we ever leave this loop and return from run(), the robot dies! At the end of the
            // loop, we call Clock.yield(), signifying that we've done everything we want to do.

            // Try/catch blocks stop unhandled exceptions, which cause your robot to explode.
            try {
                // The same run() function is called for every robot on your team, even if they are
                // different types. Here, we separate the control depending on the UnitType, so we can
                // use different strategies on different robots. If you wish, you are free to rewrite
                // this into a different control structure!

                // if(rc.getRoundNum() > 200){
                //     rc.disintegrate();
                //     return;
                // }
                if (unitType == UnitType.BABY_RAT) {
                    babyRatBehavior(rc);
                } else if (unitType == UnitType.RAT_KING) {
                    ratKingBehavior(rc);
                }
            } catch (GameActionException e) {
                // Oh no! It looks like we did something illegal in the Battlecode world. You should
                // handle GameActionExceptions judiciously, in case unexpected events occur in the game
                // world. Remember, uncaught exceptions cause your robot to explode!
                System.out.println("GameActionException");
                e.printStackTrace();
                return;

            } catch (Exception e) {
                // Oh no! It looks like our code tried to do something bad. This isn't a
                // GameActionException, so it's more likely to be a bug in our code.
                System.out.println("Exception");
                e.printStackTrace();
                return;

            } finally {
                // Signify we've done everything we want to do, thereby ending our turn.
                // This will make our code wait until the next turn, and then perform this loop again.
                // Clock.yield();
                // Or you could just never return lol
            }
            // End of loop: go back to the top. Clock.yield() has ended, so it's time for another turn!
        }

        // Your code should never reach here (unless it's intentional)! Self-destruction imminent...
    }

    // Baby Rats
    public static void babyRatBehavior(RobotController rc) throws GameActionException {
        int curTurn = rc.getRoundNum();
        if (lastSeenTurn != curTurn) {
            lastSeenTurn = curTurn;
            readGlobalArray(rc);

            updateMapBabyRat(rc);

            handleBabySqueaks(rc);

            turnsSinceCarry += 1;

            System.out.println("Baby rat turn state: " + currentState);
            drawPath(rc);
        }

        switch (currentState) {
            case INITIALIZE:

                currentState = State.EXPLORE_AND_ATTACK;

                break;
            case FIND_CHEESE:
                runFindCheese(rc);
                break;
            case RETURN_TO_KING:
                runReturnToKing(rc);
                break;
            case EXPLORE_AND_ATTACK:
                runExploreAndAttack(rc);
                break;
            case ATTACK_CAT:
                // runAttackCat(rc);
                runFleeFromCat(rc);
                break;
            case CREATE_KING:
                runSpawnRatKing(rc);
                break;
            default:
                currentState = State.EXPLORE_AND_ATTACK;
                System.out.println("Error: Unknown state " + currentState);
        }
    }

    public static void handleBabySqueaks(RobotController rc) throws GameActionException {
        int curTurn = rc.getRoundNum();
        if (lastListenedTurn < curTurn - 5) {
            lastListenedTurn = curTurn - 5;
        }
        Message[] squeaks = rc.readSqueaks(lastListenedTurn);

        for (Message squeakMsg : squeaks) {
            Squeak squeak = Squeak.fromMessage(squeakMsg);

            switch (squeak.type) {
                case CAT_FOUND:
                    rc.squeak(squeak.toInt()); // relay to other rats
                    MapLocation catLoc = squeak.toMapLocation();
                    if (!catLocations.contains(catLoc)) {
                        catLocations.add(catLoc);
                        currentState = State.ATTACK_CAT;
                    }
                    break;
                case KILLED_ENEMY_RAT_KING:
                    MapLocation killedLoc = squeak.toMapLocation();
                    rc.squeak(squeak.toInt()); // relay to other rats
                    if (!killedEnemyRatKings.contains(killedLoc)) {
                        killedEnemyRatKings.add(killedLoc);
                        if (enemyRatKingLocations.contains(killedLoc)) {
                            enemyRatKingLocations.remove(killedLoc);
                        }
                        System.out.println("Handled baby squeak: killed enemy rat king at " + killedLoc);
                    }
                    break;
                case ENEMY_RAT_KING:
                    MapLocation enemyKingLoc = squeak.toMapLocation();
                    rc.squeak(squeak.toInt()); // relay to other rats
                    if (!newEnemyRatKings.contains(enemyKingLoc)) {
                        newEnemyRatKings.add(enemyKingLoc);
                        System.out.println("Handled baby squeak: found enemy rat king at " + enemyKingLoc);
                    }
                    break;
                default:
                    // Ignore other squeaks for now
                    break;
            }
        }

        lastListenedTurn++;
        if (lastListenedTurn < curTurn - 1) {
            handleBabySqueaks(rc);
        }

    }

    public static void updateMapBabyRat(RobotController rc) throws GameActionException {
        MapInfo[] nearbyInfos = rc.senseNearbyMapInfos();

        for (MapInfo info : nearbyInfos) {
            MapLocation loc = info.getMapLocation();
            if (!knownMap.containsKey(loc)) {

                if (info.hasCheeseMine()) {
                    // Add to cheese mines
                    System.out.println("Found cheese mine at " + loc);
                    cheeseMineLocations.add(loc);

                    if (currentState != State.RETURN_TO_KING) {
                        currentState = State.FIND_CHEESE;
                    }
                }

                if (info.getCheeseAmount() > 0) {
                    // Go get cheese
                    System.out.println("Found cheese at " + loc + ", amount: " + info.getCheeseAmount());
                    if (currentState != State.RETURN_TO_KING) {
                        currentState = State.FIND_CHEESE;
                    }
                    if (cheeseTarget == null || distance(rc.getLocation(), loc) < distance(rc.getLocation(), cheeseTarget)) {
                        cheeseTarget = loc;
                    }
                }

                // Check if current path is still correct
                if (!currentPath.isEmpty() && currentPath.contains(loc) && info.isWall()) {
                    System.out.println("Current path is blocked at " + loc + ", clearing previous path");
                    currentPath.clear();
                }
            }
            knownMap.put(loc, info);
        }

        if (currentState != State.RETURN_TO_KING) {
            // Attack cat
            RobotInfo[] nearbyCats = rc.senseNearbyRobots(-1, Team.NEUTRAL);
            for (RobotInfo catInfo : nearbyCats) {
                MapLocation catLoc = catInfo.getLocation();
                if (!catLocations.contains(catLoc)) {
                    catLocations.add(catLoc);
                    System.out.println("Discovered cat at " + catLoc);
                    Squeak squeak = Squeak.fromLocation(SqueakType.CAT_FOUND, catLoc);
                    rc.squeak(squeak.toInt());

                    currentState = State.ATTACK_CAT;
                }
            }
        }

        // Find enemy kings
        RobotInfo[] nearbyEnemies = rc.senseNearbyRobots(-1, enemyTeam);
        for (RobotInfo enemyInfo : nearbyEnemies) {
            if (enemyInfo.getType().isRatKingType()) {
                MapLocation enemyLoc = enemyInfo.getLocation();
                if (!enemyRatKingLocations.contains(enemyLoc)) {
                    enemyRatKingLocations.add(enemyLoc);
                    newEnemyRatKings.add(enemyLoc);
                    System.out.println("Discovered enemy rat king at " + enemyLoc);
                    currentState = State.RETURN_TO_KING;
                }
            }
        }

        // Check if the creation of a king is required
        for (RatKingData kingData : teamRatKings.values()) {
            if (kingData.kingId == 0) {
                System.out.println("Need to create king for id " + kingData.kingId);
                currentState = State.CREATE_KING;
                futureKing = kingData;
            }
        }
    }

    public static void runFindCheese(RobotController rc) throws GameActionException {
        // search for cheese

        // pickup nearby cheese if any
        for (Direction dir : directions) {
            MapLocation loc = rc.getLocation().add(dir);

            if (rc.canPickUpCheese(loc)) {
                System.out.println("Picked up cheese at " + loc);
                rc.pickUpCheese(loc);

                if (loc.equals(cheeseTarget)) {
                    cheeseTarget = null;
                }
            }
        }

        // has found target cheese
        if (cheeseTarget != null) {
            System.out.println("Heading to cheese at " + cheeseTarget);
            if (distance(cheeseTarget, rc.getLocation()) > 1) {
                goToTarget(rc, cheeseTarget);
                return;
            }

            if (rc.canPickUpCheese(cheeseTarget)) {
                System.out.println("2Picked up cheese at " + cheeseTarget);
                rc.pickUpCheese(cheeseTarget);
                cheeseTarget = null;
            }
        }

        // System.out.println("All cheese: " + rc.getAllCheese() + ", raw cheese: " + rc.getRawCheese() + ", global cheese: " + rc.getGlobalCheese());
        if (rc.getRawCheese() >= 20) {
            System.out.println("Carrying enough cheese, returning to king");
            currentState = State.RETURN_TO_KING;
            return;
        }

        // pick a cheese mine to go to
        MapLocation target = null;
        int curDist = Integer.MAX_VALUE;
        int newDist;
        MapLocation curLoc = rc.getLocation();

        if (!newCheeseMines.isEmpty()) {
            for (MapLocation loc : newCheeseMines) {
                newDist = distance(curLoc, loc);
                if (newDist < curDist) {
                    curDist = newDist;
                    target = loc;
                }
            }
        } else if (!cheeseMineLocations.isEmpty()) {
            for (MapLocation loc : cheeseMineLocations) {
                newDist = distance(curLoc, loc);
                if (newDist < curDist) {
                    curDist = newDist;
                    target = loc;
                }
            }
        }

        if (target == null) {
            // no cheese mines found
            System.out.println("No cheese mines found, exploring");
            currentState = State.EXPLORE_AND_ATTACK;
            return;
        }

        if (!curLoc.equals(target)) {
            System.out.println("Going to cheese mine at " + target);
            goToTarget(rc, target);
            return;
        }

        // sense nearby cheese
        MapInfo[] nearbyInfos = rc.senseNearbyMapInfos();

        for (MapInfo info : nearbyInfos) {
            if (info.getCheeseAmount() > 0) {
                System.out.println("Found cheese at " + info.getMapLocation() + " amount: " + info.getCheeseAmount());
                cheeseTarget = info.getMapLocation();
            }
        }

        if (cheeseTarget == null && unitType == UnitType.BABY_RAT) {
            // Look behind himself as well to detect more entities (especially king rats)
            while (!rc.canTurn()) {
                Clock.yield();
            }
            rc.turn(rc.getDirection().rotateLeft().rotateLeft());

            for (MapInfo info : nearbyInfos) {
                if (info.getCheeseAmount() > 0) {
                    System.out.println("Found cheese at " + info.getMapLocation() + " amount: " + info.getCheeseAmount());
                    cheeseTarget = info.getMapLocation();
                }
            }
        }
    }

    public static void runReturnToKing(RobotController rc) throws GameActionException {

        int rawCheese = rc.getRawCheese();

        if (rawCheese == 0) {
            currentState = State.FIND_CHEESE;
            return;
        }

        MapLocation kingLoc = null;
        int curDist = Integer.MAX_VALUE;
        for (RatKingData kingData : teamRatKings.values()) {
            int dist = distance(rc.getLocation(), kingData.location);
            if (dist < curDist) {
                curDist = dist;
                kingLoc = kingData.location;
            }
        }

        if (kingLoc == null) {
            readGlobalArray(rc);
            System.out.println("No known king location to return to: " + teamRatKings.values());
            Clock.yield();
            currentState = State.EXPLORE_AND_ATTACK;
            return;
        }
        goToTarget(rc, kingLoc);

        if (rc.canSenseLocation(kingLoc)) {
            if (!newCheeseMines.isEmpty()) {
                MapLocation loc = newCheeseMines.removeLast();
                rc.squeak(Squeak.fromLocation(SqueakType.CHEESE_MINE, loc).toInt());
            } else if (!newEnemyRatKings.isEmpty()) {
                MapLocation loc = newEnemyRatKings.removeLast();
                rc.squeak(Squeak.fromLocation(SqueakType.ENEMY_RAT_KING, loc).toInt());
            }

            RobotInfo[] kingLocations = rc.senseNearbyRobots(kingLoc, -1, myTeam);

            for (RobotInfo robotInfo : kingLocations) {
                if (robotInfo.getType().isRatKingType()) {
                    MapLocation actualKingLoc = robotInfo.getLocation();

                    if (rc.canTransferCheese(actualKingLoc, rawCheese)) {
                        System.out.println("Transferred " + rawCheese + " cheese to king at " + kingLoc + ": I'm at " + rc.getLocation());
                        rc.transferCheese(actualKingLoc, rawCheese);
                        currentState = State.FIND_CHEESE;
                    }

                    break;
                }
            }
        }

        if (rc.canTransferCheese(kingLoc, rawCheese)) {
            System.out.println("Transferred " + rawCheese + " cheese to king at " + kingLoc + ": I'm at " + rc.getLocation());
            rc.transferCheese(kingLoc, rawCheese);
            currentState = State.FIND_CHEESE;
        }
    }

    public static void runBuildTraps(RobotController rc) throws GameActionException {
        // for (Direction dir : directions) {
        Direction dir = rc.getDirection();
        MapLocation loc = rc.getLocation().add(dir);

        if (rc.getActionCooldownTurns() > GameConstants.COOLDOWN_LIMIT) {
            Clock.yield();
        }

        boolean catTraps = rc.isCooperation();

        if (catTraps && rc.canPlaceCatTrap(loc)) {
            System.out.println("Built cat trap at " + loc);
            rc.placeCatTrap(loc);
        } else if (rc.canPlaceRatTrap(loc)) {
            System.out.println("Built rat trap at " + loc);
            rc.placeRatTrap(loc);
            // } else {
            //     continue;
        }
        // break;
        // }
    }

    public static void runExploreAndAttack(RobotController rc) throws GameActionException {
        if (rc.getRawCheese() >= 20) {
            currentState = State.RETURN_TO_KING;
            return;
        }

        if (unitType == UnitType.BABY_RAT && rc.canThrowRat() && turnsSinceCarry >= 3) {
            rc.throwRat();
        }

        for (Direction dir : directions) {
            MapLocation loc = rc.getLocation().add(dir);
            if (!rc.canSenseLocation(loc)) {
                continue;
            }

            if (unitType == UnitType.BABY_RAT && rc.canCarryRat(loc)) {
                rc.carryRat(loc);
                turnsSinceCarry = 0;
            }

            if (rc.canAttack(loc)) {
                rc.attack(loc);
            } else {
                while (rc.getActionCooldownTurns() >= GameConstants.COOLDOWN_LIMIT) {
                    Clock.yield();
                }
            }
        }

        // if (rc.getGlobalCheese() > 200 && !enemyRatKingLocations.isEmpty()) {
        //     MapLocation target = enemyRatKingLocations.get(0);
        //     System.out.println("Heading to enemy rat king at " + target);
        //     if (rc.canSenseLocation(target) && !rc.canSenseRobotAtLocation(target)) {
        //         // King either moved or was killed
        //         System.out.println("Enemy rat king at " + target + " is no longer there!");
        //         enemyRatKingLocations.remove(0);
        //     } else {
        //         exploreTarget = target;
        //     }
        // }
        if (rc.getGlobalCheese() < 200 && !cheeseMineLocations.isEmpty()) {
            MapLocation target = cheeseMineLocations.get(0);
            System.out.println("Heading to cheese mine at " + target);
            currentState = State.FIND_CHEESE;
            return;
        }

        if (exploreTarget == null) {
            // Pick a new explore target

            int off = 2;
            exploreTarget = new MapLocation(rng.nextInt(mapWidth - 2 * off) + off, rng.nextInt(mapHeight - 2 * off) + off);

            System.out.println("New explore target: " + exploreTarget + " from bounds: ( " + off + ", " + off + ") to (" + (mapWidth - off) + ", " + (mapHeight - off) + ")");
        }

        if (!goToTarget(rc, exploreTarget) || distance(rc.getLocation(), exploreTarget) < 4) {
            exploreTarget = null;
        }

        if (unitType == UnitType.BABY_RAT && rng.nextDouble() < 0.1) {
            runBuildTraps(rc);
        }
    }

    public static void runAttackCat(RobotController rc) throws GameActionException {
        if (catLocations.isEmpty()) {
            System.out.println("No known cat locations to attack.");
            currentState = State.EXPLORE_AND_ATTACK;
            return;
        }

        MapLocation curPos = rc.getLocation();
        MapLocation bestCatPos = null;
        int curDist = Integer.MAX_VALUE;
        for (MapLocation loc : catLocations) {
            for (Direction dir : catLocDirections) {
                MapLocation offLoc = loc.add(dir);
                int dist = distance(curPos, offLoc);
                if (dist < curDist) {
                    curDist = dist;
                    bestCatPos = offLoc;
                }
            }
        }

        if (bestCatPos == null) {
            currentState = State.EXPLORE_AND_ATTACK;
            return;
        }

        goToTarget(rc, bestCatPos);

        runBuildTraps(rc);

        if (rc.canAttack(bestCatPos)) {
            rc.attack(bestCatPos, rc.getRawCheese());
            System.out.println("Attacked cat at " + bestCatPos);
        } else {
            while (rc.getActionCooldownTurns() >= GameConstants.COOLDOWN_LIMIT) {
                Clock.yield();
            }
        }
    }

    public static void runSpawnRatKing(RobotController rc) throws GameActionException {
        // Spawn rat king if possible
        if (futureKing == null) {
            System.out.println("No future king data available.");
            currentState = State.EXPLORE_AND_ATTACK;
            return;
        }

        System.out.println("Spawning rat king for id " + futureKing.kingId + " at location " + futureKing.location);

        MapLocation spawnLoc = futureKing.location;

        goToTarget(rc, spawnLoc);

        if (rc.getLocation() == spawnLoc) {
            if (rc.canBecomeRatKing()) {
                rc.becomeRatKing();
                System.out.println("Spawned rat king at " + spawnLoc);
                futureKing.kingId = rc.getID();
                teamRatKings.put(futureKing.kingId, futureKing);
                futureKing = null;

                unitType = rc.getType();
                currentState = State.INITIALIZE;

            } else {

                System.out.println("Could not spawn rat king.");
            }
        }
    }

    // Rat king
    public static void ratKingBehavior(RobotController rc) throws GameActionException {

        // System.out.println("Rat king turn state: " + currentState);
        int curTurn = rc.getRoundNum();
        if (lastSeenTurn != curTurn) {
            lastSeenTurn = curTurn;
            readGlobalArray(rc);

            updateMapKingRat(rc);

            handleKingSqueaks(rc);

            writeGlobalArray(rc);

            kingCollectCheese(rc);
        }

        for (int i = 0; i < currentPath.size() - 1; i++) {
            MapLocation before = currentPath.get(i);
            MapLocation after = currentPath.get(i + 1);
            rc.setIndicatorLine(before, after, 0, 255, 255);
        }

        switch (currentState) {
            case INITIALIZE:
                // Store king location in shared array
                kingLocation = new MapLocation(rng.nextInt(rc.getMapWidth() - 1) + 1, rng.nextInt(rc.getMapHeight() - 1) + 1);

                mapWidth = rc.getMapWidth();
                mapHeight = rc.getMapHeight();

                currentState = State.SPAWN_RATS;

            case SPAWN_RATS:
                kingSpawnBabyRats(rc);

                // Get in position
                if (!rc.getLocation().equals(kingLocation)) {
                    goToTarget(rc, kingLocation);
                }

                break;
            case FLEE_FROM_CAT:
                // Flee from cat
                runFleeFromCat(rc);
                break;
            // case EXPLORE_AND_ATTACK:
            //     runExploreAndAttack(rc);
            //     break;
            default:
                System.out.println("Error: Unknown state " + currentState);
                currentState = State.SPAWN_RATS;
        }

        Clock.yield();
    }

    public static void handleKingSqueaks(RobotController rc) throws GameActionException {
        int curTurn = rc.getRoundNum();
        if (lastListenedTurn < curTurn - 5) {
            lastListenedTurn = curTurn - 5;
        }
        Message[] squeaks = rc.readSqueaks(lastListenedTurn);

        for (Message squeakMsg : squeaks) {
            Squeak squeak = Squeak.fromMessage(squeakMsg);

            switch (squeak.type) {
                case CHEESE_MINE:
                    MapLocation mineLoc = squeak.toMapLocation();
                    if (!cheeseMineLocations.contains(mineLoc)) {
                        cheeseMineLocations.add(mineLoc);
                        System.out.println("Handled king squeak: found cheese mine at " + mineLoc);
                    }
                    break;
                case ENEMY_RAT_KING:
                    MapLocation enemyKingLoc = squeak.toMapLocation();
                    if (!enemyRatKingLocations.contains(enemyKingLoc)) {
                        enemyRatKingLocations.add(enemyKingLoc);
                        System.out.println("Handled king squeak: found enemy rat king at " + enemyKingLoc);
                    }
                    break;
                case CAT_FOUND:
                    MapLocation catLoc = squeak.toMapLocation();
                    if (!catLocations.contains(catLoc)) {
                        catLocations.add(catLoc);
                        System.out.println("Handled king squeak: found cat at " + catLoc);
                    }
                    catPos = catLoc;
                    lastCatSeenTurn = curTurn;
                    currentState = State.FLEE_FROM_CAT;
                    break;
                default:
                    // Ignore other squeaks for now (INVALID)
                    break;
            }
        }

        lastListenedTurn++;
        if (lastListenedTurn < curTurn - 1) {
            handleKingSqueaks(rc);
        }

    }

    public static void updateMapKingRat(RobotController rc) throws GameActionException {
        MapInfo[] nearbyInfos = rc.senseNearbyMapInfos();

        for (MapInfo info : nearbyInfos) {
            MapLocation loc = info.getMapLocation();
            if (!knownMap.containsKey(loc)) {
                // Check if current path is still correct
                if (!currentPath.isEmpty() && info.isWall()) {
                    boolean blocked = currentPath.contains(loc);
                    if (!blocked) {
                        // Check cardinal directions
                        for (Direction dir : Direction.cardinalDirections()) {
                            if (currentPath.contains(loc.add(dir))) {
                                blocked = true;
                                break;
                            }
                        }
                    }

                    if (!blocked) {
                        // Check diagonal directions (should be less likely to happen)
                        for (Direction dir : Direction.cardinalDirections()) {
                            if (currentPath.contains(loc.add(dir.rotateLeft()))) {
                                blocked = true;
                                break;
                            }
                        }
                    }

                    if (blocked) {
                        System.out.println("Current path is blocked at " + loc + ", clearing previous path");
                        currentPath.clear();
                    }

                }
            }
            knownMap.put(loc, info);
        }

        // Flee from cats
        RobotInfo[] nearbyCats = rc.senseNearbyRobots(-1, Team.NEUTRAL);
        for (RobotInfo catInfo : nearbyCats) {
            MapLocation catLoc = catInfo.getLocation();
            if (!catLocations.contains(catLoc)) {
                catLocations.add(catLoc);
                System.out.println("Discovered cat at " + catLoc);
                Squeak squeak = Squeak.fromLocation(SqueakType.CAT_FOUND, catLoc);
                rc.squeak(squeak.toInt());

                currentState = State.FLEE_FROM_CAT;
                catPos = catLoc;
                lastCatSeenTurn = rc.getRoundNum();
            }
        }

        // Update alive rats count
        RobotInfo[] nearbyAllies = rc.senseNearbyRobots(-1, myTeam);
        for (RobotInfo allyInfo : nearbyAllies) {
            if (allyInfo.getType().isBabyRatType()) {
                int allyId = allyInfo.getID();
                lastSeenRat.put(allyId, rc.getRoundNum());
            }
        }

        List<Integer> deadRats = new ArrayList<>();
        for (Map.Entry<Integer, Integer> entry : lastSeenRat.entrySet()) {
            int allyId = entry.getKey();
            int lastSeen = entry.getValue();
            if (rc.getRoundNum() - lastSeen > 10) {
                deadRats.add(allyId);
            }
        }

        for (int deadRatId : deadRats) {
            lastSeenRat.remove(deadRatId);
        }
        ratsAlive = lastSeenRat.size();

        // Update dead kings count
        for (Map.Entry<Integer, RatKingData> entry : teamRatKings.entrySet()) {
            int kingId = entry.getKey();
            if (kingId == -1) {
                continue;
            }
            RatKingData kingData = entry.getValue();
            int val = (rc.getRoundNum() % 1024) - kingData.lastSeenTurn;
            if (val < 0) {
                val += 1024;
            }
            if (val > 20) {
                System.out.println("Detected dead king with ID " + kingId + " last seen at turn " + kingData.lastSeenTurn);
                teamRatKings.remove(kingId);

                // Create a new entry with a random position
                RatKingData newKingData = new RatKingData(
                        0, // Random negative id
                        new MapLocation(rng.nextInt(mapWidth - 1) + 1, rng.nextInt(mapHeight - 1) + 1),
                        rc.getRoundNum() + 100
                );

                deadKings.put(kingId, newKingData);
                System.out.println("Removed dead king with ID " + kingId + ", added placeholder king at " + newKingData.location);
            }
        }
    }

    public static void kingSpawnBabyRats(RobotController rc) throws GameActionException {

        // Spawn rats if possible
        // if (ratsAlive > 0) {
        //     // Clock.yield();
        //     return;
        // }
        if (rc.getGlobalCheese() < 1000) {
            System.out.println("Not enough global cheese to spawn baby rats, waiting.");
            // Clock.yield();
            return;
        }

        System.out.println("Spawning baby rats, currently alive: " + ratsAlive + " cheese: " + rc.getGlobalCheese());

        boolean spawned = false;
        for (Direction dir : directions) {
            MapLocation loc = rc.getLocation().add(dir).add(dir);
            if (rc.canBuildRat(loc)) {
                // Assign an index to the rat
                rc.writeSharedArray(64 - ratsAlive * 2 - 2, rc.getID());
                rc.writeSharedArray(64 - ratsAlive * 2 - 1 - 2, ratsAlive);
                System.out.println("Spawning rat with index " + ratsAlive);
                ratsAlive += 1;

                spawned = true;
                rc.buildRat(loc);
            }
        }

        if (!spawned) {
            System.out.println("Could not spawn any rats.");
        }
    }

    public static void kingCollectCheese(RobotController rc) throws GameActionException {
        // Collect nearby cheese
        List<MapLocation> borders = squareBorderPositions(rc.getLocation(), 2);
        for (MapLocation loc : borders) {

            if (rc.canPickUpCheese(loc)) {
                System.out.println("King picked up cheese at " + loc);
                rc.pickUpCheese(loc);
            }

            // Rat king can't attack??
            if (rc.canAttack(loc)) {
                rc.attack(loc);
                System.out.println("King attacked at " + loc);
            }
        }
    }

    public static void runFleeFromCat(RobotController rc) throws GameActionException {
        int curTurn = rc.getRoundNum();
        if (lastCatSeenTurn < curTurn - 20) {
            System.out.println("Haven't seen cat for a while, resuming normal behavior.");
            currentState = State.EXPLORE_AND_ATTACK;
            return;
        }

        System.out.println("Fleeing, found cat at " + catPos);

        goToTarget(rc, catPos, true);
    }

    // Utils
    public static void writeGlobalArray(RobotController rc) throws GameActionException {
        int cur = 0;

        readGlobalArray(rc);

        // Handle team rat king objects
        boolean wroteCurKing = false;
        for (int i = 0; i < GameConstants.MAX_NUMBER_OF_RAT_KINGS; i++) {
            int kingId = rc.readSharedArray(cur);
            if (deadKings.containsKey(kingId)) {
                // Write dead king placeholder
                RatKingData deadKingData = deadKings.get(kingId);
                rc.writeSharedArray(cur, deadKingData.kingId);
                rc.writeSharedArray(cur + 1, deadKingData.location.x);
                rc.writeSharedArray(cur + 2, deadKingData.location.y);
                rc.writeSharedArray(cur + 3, deadKingData.lastSeenTurn);
            }
            if (!wroteCurKing && (kingId == 0 || kingId == rc.getID())) {
                // Write the current king data here
                wroteCurKing = true;
                RatKingData kingData = teamRatKings.get(rc.getID());
                if (kingData == null) {
                    kingData = new RatKingData(rc.getID(), rc.getLocation(), rc.getRoundNum());
                    teamRatKings.put(rc.getID(), kingData);
                }

                // Update to latest data
                kingData.location = rc.getLocation();
                kingData.lastSeenTurn = rc.getRoundNum() % 1024;

                rc.writeSharedArray(cur, rc.getID());
                rc.writeSharedArray(cur + 1, kingData.location.x);
                rc.writeSharedArray(cur + 2, kingData.location.y);
                rc.writeSharedArray(cur + 3, kingData.lastSeenTurn);
            }
            if (wroteCurKing && kingId == rc.getID()) {
                // Erase previous position of this king
                rc.writeSharedArray(cur, 0);
            }
            cur += 4;
        }

        // Handle MapLocation arrays
        List<List<MapLocation>> locations = Arrays.asList(
                cheeseMineLocations,
                catLocations,
                enemyRatKingLocations
        );
        for (List<MapLocation> array : locations) {
            // Write size
            rc.writeSharedArray(cur, array.size() * 2);
            cur += 1;

            // Write values
            for (MapLocation loc : array) {
                rc.writeSharedArray(cur, loc.x);
                rc.writeSharedArray(cur + 1, loc.y);
                cur += 2;
            }
        }
    }

    public static void readGlobalArray(RobotController rc) throws GameActionException {
        // Read all data from global array
        // For each value type, we have the size of the array, then the values
        // In order: team king rat locations, cheese mine locations, cat locations, enemy rat king locations

        int cur = 0;

        // Handle team rat king objects
        teamRatKings.clear();
        for (int i = 0; i < GameConstants.MAX_NUMBER_OF_RAT_KINGS; i++) {
            int kingId = rc.readSharedArray(cur);
            if (kingId != 0) {
                int x = rc.readSharedArray(cur + 1);
                int y = rc.readSharedArray(cur + 2);
                int kingLastSeenTurn = rc.readSharedArray(cur + 3);

                MapLocation loc = new MapLocation(x, y);
                RatKingData kingData = new RatKingData(kingId, loc, kingLastSeenTurn);
                teamRatKings.put(kingId, kingData);
            }
            cur += 4;
        }

        List<List<MapLocation>> locations = Arrays.asList(
                cheeseMineLocations,
                catLocations,
                enemyRatKingLocations
        );
        for (List<MapLocation> array : locations) {
            int size = rc.readSharedArray(cur);
            cur += 1;
            for (int i = 0; i < size; i += 2) {
                int x = rc.readSharedArray(cur + i);
                int y = rc.readSharedArray(cur + i + 1);
                MapLocation loc = new MapLocation(x, y);
                if (!array.contains(loc)) {
                    array.add(loc);
                }
            }

            cur += size;
        }
    }

    public static boolean goToTarget(RobotController rc, MapLocation target) throws GameActionException {
        return goToTarget(rc, target, false);
    }

    public static boolean goToTarget(RobotController rc, MapLocation target, boolean reversed) throws GameActionException {
        if (!reversed) {
            System.out.println("Going to target " + target + " from " + rc.getLocation());
        } else {
            System.out.println("Fleeing from target " + target + " from " + rc.getLocation());
        }
        boolean moved = true;
        int moves = 0;
        while (moved && moves < 3 && Clock.getBytecodesLeft() > 2000) { // Limit moves to prevent bytecode timeout
            Direction dir = A_star(rc, target, reversed);
            if (dir == null) {
                System.out.println("No path to target " + target + " found.");
                return false;
            }

            moved = moveTo(rc, dir);
            moves++;
        }
        return true;
    }

    public static boolean moveTo(RobotController rc, Direction dir) throws GameActionException {
        return moveTo(rc, dir, true);
    }

    public static boolean moveTo(RobotController rc, Direction dir, boolean yield) throws GameActionException {
        if (!rc.getDirection().equals(dir)) {

            if (rc.canTurn(dir)) {
                rc.turn(dir);
            } else {
                // System.out.println("Cannot turn to " + dir);
                if (rc.getTurningCooldownTurns() >= GameConstants.COOLDOWN_LIMIT) {
                    if (yield) {
                        Clock.yield();
                    } else {
                        return false;
                    }
                }
                return false;
            }
        }

        if (unitType.isBabyRatType()) {
            MapLocation nextLoc = rc.getLocation().add(dir);
            if (rc.canRemoveDirt(nextLoc)) {
                rc.removeDirt(nextLoc);
                System.out.println("Removed dirt at " + nextLoc);
            } else {
                if (rc.getActionCooldownTurns() >= GameConstants.COOLDOWN_LIMIT) {
                    if (yield) {
                        Clock.yield();
                    }

                    return false;
                }
            }
        } else if (unitType.isRatKingType()) {
            MapLocation frontLoc = rc.getLocation().add(dir);
            Direction curdir = dir.rotateLeft();
            for (int i = 0; i < 3; i++) {
                MapLocation nextLoc = frontLoc.add(curdir);
                if (rc.canRemoveDirt(nextLoc)) {
                    rc.removeDirt(nextLoc);
                    System.out.println("Removed dirt at " + nextLoc);
                } else {
                    if (rc.getActionCooldownTurns() >= GameConstants.COOLDOWN_LIMIT) {
                        if (yield) {
                            Clock.yield();
                        }
                        return false;
                    }
                }
                curdir = curdir.rotateRight();
            }

        }

        if (rc.canMove(dir)) {
            rc.move(dir);
            if (unitType.isRatKingType()) {
                writeGlobalArray(rc);
            }
            // System.out.println("Moved to " + rc.getLocation());
        } else {
            if (rc.getMovementCooldownTurns() >= GameConstants.COOLDOWN_LIMIT) {
                if (yield) {
                    Clock.yield();
                } else {
                    return false;
                }
            } else {
                // Something is blocking the way, recompute path
                System.out.println("Cannot move to " + dir + ", recomputing path");
                currentPath.clear();
            }
            return false;
        }

        return true;

    }

    public static Direction A_star(RobotController rc, MapLocation target, boolean reversed) throws GameActionException {
        // Pathfinding algorithm: Normal mode finds path to target, reversed mode finds path away from target (fleeing)
        // Uses priority-based exploration on known map positions, assuming unknown areas are walkable
        // Supports progressive computation: resumes from saved state if interrupted by bytecode limits

        // Green dot on target for debugging
        rc.setIndicatorDot(target, 0, 255, 0);

        // If we have a cached path to the same target, follow it
        if (!currentPath.isEmpty() && target.equals(currentTarget)) {
            // Follow previous path (stored in reverse order: from target to start)

            int size = currentPath.size();
            if (size >= 2 && currentPath.get(size - 2).equals(rc.getLocation())) {
                currentPath.remove(size - 1); // Remove the current position from path
                size -= 1;
            }

            if (size > 1) {
                if (currentPath.get(size - 1).equals(rc.getLocation())) {
                    MapLocation nextStep = currentPath.get(size - 2);
                    return rc.getLocation().directionTo(nextStep);
                } else {
                    System.out.println("Previous path is no longer valid, recomputing");
                    // System.out.println("Current location: " + rc.getLocation() + ", next in path: " + currentPath.get(size - 1));
                }
            }
        }

        // Reset for new path computation
        currentTarget = target;
        currentPath.clear();

        MapLocation currentLocation;

        // Priority queue for exploration: frontier of locations to explore
        PriorityQueue<MapLocation> frontier;
        // Map to track parent locations for path reconstruction
        Map<MapLocation, MapLocation> cameFrom = new HashMap<>();
        // Map to track depth (number of ancestor links to origin node)
        Map<MapLocation, Integer> depth = new HashMap<>();
        // Set of obstacle locations to avoid
        HashSet<MapLocation> obstacles = new HashSet<>();
        // Set of processed locations to avoid re-processing
        HashSet<MapLocation> processed = new HashSet<>();
        // Set of target locations
        HashSet<MapLocation> targets = new HashSet<>();
        int iterations = 0;

        targets.add(target);

        // Initialize new pathfinding
        currentLocation = rc.getLocation();
        Comparator<MapLocation> comparator = reversed
                ? (a, b) -> -compareDist(target, a, b)
                : (a, b) -> compareDist(target, a, b);
        frontier = new PriorityQueue<>(comparator);
        frontier.add(currentLocation); // Always start exploring from current location

        // Initialize depth
        depth.put(currentLocation, 0);

        for (int j = 0; j < 2; j++) {
            // Scan nearby robots for obstacles and special handling for entities at target
            for (RobotInfo robotInfo : rc.senseNearbyRobots()) {
                if (robotInfo.ID == rc.getID()) {
                    continue; // Skip self
                }

                MapLocation entityLocation = robotInfo.getLocation();
                obstacles.add(entityLocation);

                boolean entityAtTarget = entityLocation.equals(target);

                if (robotInfo.getType().isRatKingType()) {
                    // Rat kings occupy multiple cells; avoid adjacent cells too
                    for (Direction dir : directions) {
                        obstacles.add(entityLocation.add(dir));
                        if (entityLocation.add(dir).equals(target)) {
                            entityAtTarget = true;
                        }
                    }

                    if (entityAtTarget) {
                        // If target is inside rat king, add adjacent cells to targets
                        for (Direction dir : directions) {
                            targets.add(entityLocation.add(dir));
                            cameFrom.put(entityLocation, entityLocation.add(dir));
                        }
                    }
                } else if (robotInfo.getType().isCatType()) {
                    // Cats have specific adjacent directions to avoid
                    MapLocation catLocation = robotInfo.getLocation();
                    for (Direction dir : catLocDirections) {
                        obstacles.add(catLocation.add(dir));
                        if (catLocation.add(dir).equals(target)) {
                            entityAtTarget = true;
                        }
                    }

                    if (entityAtTarget) {
                        // If target is near cat, add adjacent cells to frontier
                        for (Direction dir : catLocDirections) {
                            targets.add(entityLocation.add(dir));
                            cameFrom.put(entityLocation, entityLocation.add(dir));
                        }
                    }
                }

                if (unitType.isRatKingType() || obstacles.size() <= 1) {
                    break;
                } else {
                    while (rc.getTurningCooldownTurns() >= GameConstants.COOLDOWN_LIMIT) {
                        Clock.yield();
                    }
                    rc.turn(rc.getDirection().opposite());
                }
            }
        }

        while (!frontier.isEmpty()) {
            iterations += 1;
            MapLocation currentNode = frontier.poll();
            if (processed.contains(currentNode)) {
                continue;
            }
            processed.add(currentNode);
            rc.setIndicatorDot(target, 0, 255, 0); // Keep target dot

            if (reversed && iterations > 50) {
                // For fleeing, limit exploration to avoid long computations; reconstruct path to current explored node
                System.out.println("A*: Reached max iterations for fleeing pathfinding, reconstructing path");
                return _reconstruct_path(rc, currentNode, currentLocation, cameFrom);
            }
            rc.setIndicatorDot(currentNode, 255, 0, 0); // Red dot on current node for debugging

            // Explore all 8 neighboring directions
            for (Direction dir : directions) {
                MapLocation neighbor = currentNode.add(dir);

                if (!reversed && targets.contains(neighbor)) {
                    // In normal mode, found target; reconstruct full path
                    cameFrom.put(neighbor, currentNode);
                    return _reconstruct_path(rc, currentLocation, neighbor, cameFrom);
                }

                int boundaryOffset = 0;
                if (unitType == UnitType.BABY_RAT) {
                    if (obstacles.contains(neighbor)) {
                        continue; // Avoid obstacles
                    }
                } else if (unitType == UnitType.RAT_KING) {
                    boundaryOffset = 1; // Kings need extra space
                    boolean isValid = true;
                    Direction curdir = currentNode.directionTo(neighbor);

                    if (isValid && curdir.dy != 0 && curdir.dx != 0) {
                        // Diagonal movement, check corner
                        MapLocation cornerLoc = currentNode.translate(curdir.dx * 3, curdir.dy * 3);

                        if (!_is_cell_passable(cornerLoc, knownMap, obstacles)) {
                            isValid = false; // Adjacent to wall or obstacle, king can't fit
                        }
                    }

                    if (isValid && curdir.dx != 0) {
                        for (int i = -1; i <= 1; i++) {
                            MapLocation sideLoc = currentNode.translate(curdir.dx * 3, i);

                            if (!_is_cell_passable(sideLoc, knownMap, obstacles)) {
                                isValid = false; // Adjacent to wall or obstacle, king can't fit
                                break;
                            }
                        }
                    }
                    if (isValid && curdir.dy != 0) {
                        for (int i = -1; i <= 1; i++) {
                            MapLocation sideLoc = currentNode.translate(i, curdir.dy * 3);

                            if (!_is_cell_passable(sideLoc, knownMap, obstacles)) {
                                isValid = false; // Adjacent to wall or obstacle, king can't fit
                                break;
                            }
                        }
                    }

                    if (!isValid) {
                        continue;
                    }
                }

                // Check map boundaries
                if (neighbor.x < boundaryOffset || neighbor.y < boundaryOffset
                        || neighbor.x >= mapWidth - boundaryOffset || neighbor.y >= mapHeight - boundaryOffset) {
                    continue; // Out of bounds
                }

                // rc.setIndicatorDot(neighbor, 0, 255, 255);
                if (!cameFrom.containsKey(neighbor)) {
                    cameFrom.put(neighbor, currentNode); // Record parent
                    depth.put(neighbor, depth.get(currentNode) + 1); // Track depth
                    if (!knownMap.containsKey(neighbor)) {
                        // Unknown area, assume walkable
                        frontier.add(neighbor);
                    } else {
                        MapInfo info = knownMap.get(neighbor);
                        if (!info.isWall()) {
                            // Known walkable area (dirt can be removed)
                            frontier.add(neighbor);
                        }
                    }
                }
            }
        }

        // No path found
        System.out.println("A*: Could not find path to target " + target);
        return null;
    }

    public static Direction _reconstruct_path(RobotController rc, MapLocation start, MapLocation target, Map<MapLocation, MapLocation> cameFrom) throws GameActionException {
        // Reconstruct path by starting from target and following cameFrom backwards to start
        currentPath.clear();
        MapLocation current = target;
        HashSet<MapLocation> visited = new HashSet<>();
        int iter = 0;
        int maxIter = 2000; // Increased to prevent issues with large explorations

        while (!current.equals(start) && iter < maxIter) {
            if (visited.contains(current)) {
                System.out.println("A*: Cycle detected in path reconstruction");
                return null;
            }
            visited.add(current);
            currentPath.add(current);
            current = cameFrom.get(current);
            if (current == null) {
                // Path reconstruction failed
                System.out.println("A*: Path reconstruction failed - reached null from " + target + " towards " + start);
                return null;
            }
            iter++;
        }

        if (iter >= maxIter) {
            System.out.println("A*: Path reconstruction exceeded max iterations (" + maxIter + ")");
            return null;
        }

        if (!current.equals(start)) {
            // Didn't reach start
            System.out.println("A*: Path reconstruction failed - didn't reach start " + start + " from " + target);
            return null;
        }

        currentPath.add(start);
        currentPath = currentPath.reversed();

        if (currentPath.size() < 2) {
            // No movement needed
            return null;
        }

        System.out.println("A*: Computed path: " + currentPath);
        return rc.getLocation().directionTo(currentPath.get(1));
    }

    public static boolean _is_cell_passable(MapLocation cell, Map<MapLocation, MapInfo> knownMap, HashSet<MapLocation> obstacles) {
        MapInfo info = knownMap.get(cell);
        if (info != null && info.isWall()) {
            return false; // Corner blocked
        }
        if (obstacles.contains(cell)) {
            return false; // Corner blocked
        }
        return true;

    }

    public static void drawPath(RobotController rc) throws GameActionException {
        for (int i = 0; i < currentPath.size() - 1; i++) {
            MapLocation before = currentPath.get(i);
            MapLocation after = currentPath.get(i + 1);
            rc.setIndicatorLine(before, after, 0, 0, 255);
        }
    }

    // Math utils
    public static int distance(MapLocation source, MapLocation dest) {
        return Math.max(Math.abs(source.x - dest.x), Math.abs(source.y - dest.y));
    }

    public static int compareDist(MapLocation source, MapLocation a, MapLocation b) {
        return Integer.compare(distance(source, a), distance(source, b));
    }

    public static List<MapLocation> squareBorderPositions(MapLocation center, int radius) {
        if (radius <= 0) {
            return new ArrayList<>();
        }
        List<MapLocation> borders = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            borders.add(new MapLocation(center.x + dx, center.y - radius));
            borders.add(new MapLocation(center.x + dx, center.y + radius));
        }
        for (int dy = -radius + 1; dy <= radius - 1; dy++) {
            borders.add(new MapLocation(center.x - radius, center.y + dy));
            borders.add(new MapLocation(center.x + radius, center.y + dy));
        }
        return borders;
    }
}

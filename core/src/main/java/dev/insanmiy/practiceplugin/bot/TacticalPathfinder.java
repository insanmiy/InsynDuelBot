package dev.insanmiy.practiceplugin.bot;

import dev.insanmiy.practiceplugin.config.Arena;
import java.util.*;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;

public final class TacticalPathfinder {

  public enum ActionType {
    WALK,
    JUMP_UP,
    DROP,
    PARKOUR,
    SWIM
  }

  public record Waypoint(int x, int y, int z, ActionType action) {
    public Location toLocation(World world) {
      return new Location(world, x + 0.5, y, z + 0.5);
    }
  }

  public record Path(List<Waypoint> waypoints, boolean reachesGoal) {
    public Path {
      waypoints = List.copyOf(waypoints);
    }
    public boolean isEmpty() {
      return waypoints == null || waypoints.isEmpty();
    }

    public int size() {
      return waypoints == null ? 0 : waypoints.size();
    }

    public Waypoint get(int index) {
      return waypoints.get(index);
    }
  }

  private static final int[][] CARDINALS = {
    {1, 0}, {-1, 0}, {0, 1}, {0, -1}
  };

  private static final int[][] DIAGONALS = {
    {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
  };
  private static final double DIAGONAL_COST = Math.sqrt(2);
  private static final int MAX_DRY_DROP = 4;
  private static final int MAX_WATER_DROP = 12;

  private static final class Node implements Comparable<Node> {
    final int x, y, z;
    final ActionType action;
    final Node parent;
    final double gScore;
    final double fScore;
    final double hScore;

    Node(int x, int y, int z, ActionType action, Node parent, double gScore, double fScore, double hScore) {
      this.x = x;
      this.y = y;
      this.z = z;
      this.action = action;
      this.parent = parent;
      this.gScore = gScore;
      this.fScore = fScore;
      this.hScore = hScore;
    }

    @Override
    public int compareTo(Node o) {
      int order = Double.compare(fScore, o.fScore);
      return order != 0 ? order : Double.compare(hScore, o.hScore);
    }
  }

  private TacticalPathfinder() {}

  public static boolean hasWalkablePath(World world, Location start, Location destination) {
    Path p = findPath(world, start, destination, 400);
    return p != null && p.reachesGoal();
  }

  public static Path findPath(World world, Location start, Location destination, int maxNodes) {
    return findPath(world, start, destination, maxNodes, null);
  }

  public static Path findPath(
      World world, Location start, Location destination, int maxNodes, Arena arena) {
    if (world == null || start == null || destination == null) return null;
    if (!world.equals(start.getWorld()) || !world.equals(destination.getWorld()) || maxNodes <= 0) return null;

    int sx = start.getBlockX();
    int sy = findStandingY(world, sx, Location.locToBlock(start.getY()), start.getBlockZ());
    int sz = start.getBlockZ();

    int dx = destination.getBlockX();
    int dy = findStandingY(world, dx, Location.locToBlock(destination.getY()), destination.getBlockZ());
    int dz = destination.getBlockZ();

    // Already at goal
    if (sx == dx && sy == dy && sz == dz && withinArena(arena, world, dx, dy, dz)) {
      return new Path(List.of(new Waypoint(dx, dy, dz, ActionType.WALK)), true);
    }

    PriorityQueue<Node> openSet = new PriorityQueue<>();
    Map<Long, Double> gScores = new HashMap<>();

    double initialH = heuristic(sx, sy, sz, dx, dy, dz);
    Node startNode = new Node(sx, sy, sz, ActionType.WALK, null, 0.0, initialH, initialH);
    openSet.add(startNode);
    gScores.put(pack(sx, sy, sz), 0.0);

    Node bestNode = startNode;
    int expansions = 0;

    while (!openSet.isEmpty() && expansions < maxNodes) {
      Node current = openSet.poll();
      long currentKey = pack(current.x, current.y, current.z);
      Double recordedG = gScores.get(currentKey);
      if (recordedG != null && current.gScore > recordedG + 0.0001) {
        continue;
      }
      expansions++;

      if (Math.abs(current.y - dy) < Math.abs(bestNode.y - dy)
          || (Math.abs(current.y - dy) == Math.abs(bestNode.y - dy)
              && current.hScore < bestNode.hScore)) {
        bestNode = current;
      }

      if (current.x == dx && current.y == dy && current.z == dz) {
        return buildPath(world, current, true);
      }

      // Expand cardinal directions
      for (int[] dir : CARDINALS) {
        expandDirection(world, arena, current, dir[0], dir[1], false, dx, dy, dz, openSet, gScores);
      }

      for (int[] dir : DIAGONALS) {
        if (!standable(world, current.x + dir[0], current.y, current.z)
            || !standable(world, current.x, current.y, current.z + dir[1])) {
          continue;
        }
        expandDirection(world, arena, current, dir[0], dir[1], true, dx, dy, dz, openSet, gScores);
      }
    }

    // If goal not strictly reached, return best partial path if it made progress towards the target
    if (bestNode != startNode && (bestNode.hScore < initialH - 0.75 || Math.abs(bestNode.y - dy) < Math.abs(startNode.y - dy))) {
      return buildPath(world, bestNode, false);
    }

    return null;
  }

  private static void expandDirection(
      World world,
      Arena arena,
      Node current,
      int dx,
      int dz,
      boolean isDiagonal,
      int targetX,
      int targetY,
      int targetZ,
      PriorityQueue<Node> openSet,
      Map<Long, Double> gScores) {

    int nx = current.x + dx;
    int nz = current.z + dz;
    int cy = current.y;
    if (!withinArena(arena, world, nx, cy + 1, nz)) return;

    // 1. Same level walk (cy)
    Block nextFeet = TacticalMovement.getBlock(world, nx, cy, nz);
    Block nextHead = TacticalMovement.getBlock(world, nx, cy + 1, nz);
    Block nextFloor = TacticalMovement.getBlock(world, nx, cy - 1, nz);
    if (isPassable(nextFeet) && isPassable(nextHead) && isFloor(nextFloor)
        && withinArena(arena, world, nx, cy, nz)) {
      boolean inWater = TacticalMovement.water(nextFeet) || TacticalMovement.water(nextFloor);
      double cost = current.gScore + (isDiagonal ? DIAGONAL_COST : 1.0) + (inWater ? 2.0 : 0.0);
      tryAddNode(
          current,
          nx,
          cy,
          nz,
          inWater ? ActionType.SWIM : ActionType.WALK,
          cost,
          targetX,
          targetY,
          targetZ,
          openSet,
          gScores);
    }
    if (isDiagonal) return;

    // 2. Step up 1 block (cy + 1) onto solid ground or upward through water
    if (isFloor(nextFeet)
        && isPassable(nextHead)
        && isPassable(TacticalMovement.getBlock(world, nx, cy + 2, nz))
        && isPassable(TacticalMovement.getBlock(world, current.x, cy + 2, current.z))) {
      boolean intoWater = TacticalMovement.water(nextHead);
      double cost = current.gScore + 1.35 + (intoWater ? 1.5 : 0.0);
      tryAddNode(current, nx, cy + 1, nz, ActionType.JUMP_UP, cost, targetX, targetY, targetZ, openSet, gScores);
    }

    // Deep drops need water. Short dry drops remain available with a landing cost.
    if (isPassable(nextFeet) && isPassable(nextHead) && !isFloor(nextFloor)) {
      Block dropSpace = nextFloor;
      for (int drop = 1; drop <= MAX_WATER_DROP; drop++) {
        int dropY = cy - drop;
        if (!withinArena(arena, world, nx, dropY, nz) || !isPassable(dropSpace)) break;
        Block landingFloor = TacticalMovement.getBlock(world, nx, dropY - 1, nz);
        if (TacticalMovement.water(landingFloor)) {
          double cost = current.gScore + 3.5;
          tryAddNode(current, nx, dropY, nz, ActionType.SWIM, cost, targetX, targetY, targetZ, openSet, gScores);
          break;
        }
        if (isFloor(landingFloor)) {
          if (drop <= MAX_DRY_DROP) {
            double cost = current.gScore + 1.0 + drop * .35 + (drop > 3 ? 5.0 : 0.0);
            tryAddNode(current, nx, dropY, nz, ActionType.DROP, cost, targetX, targetY, targetZ, openSet, gScores);
          }
          break;
        }
        dropSpace = landingFloor;
      }
    }

    // Jump across a one-block gap with clear takeoff, flight, and landing space.
    if (isPassable(nextFloor) && !TacticalMovement.water(nextFloor)
        && isPassable(nextFeet) && isPassable(nextHead)
        && isPassable(TacticalMovement.getBlock(world, current.x, cy + 2, current.z))
        && isPassable(TacticalMovement.getBlock(world, nx, cy + 2, nz))) {
      int landingX = nx + dx;
      int landingZ = nz + dz;
      if (withinArena(arena, world, landingX, cy, landingZ)
          && standable(world, landingX, cy, landingZ)
          && isPassable(TacticalMovement.getBlock(world, landingX, cy + 2, landingZ))) {
        double cost = current.gScore + 2.2;
        tryAddNode(current, landingX, cy, landingZ, ActionType.PARKOUR, cost, targetX, targetY, targetZ, openSet, gScores);
      }
    }
  }

  private static boolean withinArena(Arena arena, World world, int x, int y, int z) {
    return arena == null || arena.contains(world, x + .5, y, z + .5);
  }

  private static boolean standable(World world, int x, int y, int z) {
    return isPassable(TacticalMovement.getBlock(world, x, y, z))
        && isPassable(TacticalMovement.getBlock(world, x, y + 1, z))
        && isFloor(TacticalMovement.getBlock(world, x, y - 1, z));
  }

  public static boolean canLandAt(World world, Waypoint point) {
    return standable(world, point.x(), point.y(), point.z());
  }

  private static void tryAddNode(
      Node parent,
      int x,
      int y,
      int z,
      ActionType action,
      double gScore,
      int tx,
      int ty,
      int tz,
      PriorityQueue<Node> openSet,
      Map<Long, Double> gScores) {
    long key = pack(x, y, z);
    Double existing = gScores.get(key);
    if (existing != null && gScore >= existing - 0.0001) {
      return;
    }
    gScores.put(key, gScore);
    double h = heuristic(x, y, z, tx, ty, tz);
    openSet.add(new Node(x, y, z, action, parent, gScore, gScore + h, h));
  }

  private static double heuristic(int x, int y, int z, int tx, int ty, int tz) {
    int dx = Math.abs(tx - x);
    int dz = Math.abs(tz - z);
    // Octile distance for 8-direction movement
    double hDist = (dx + dz) + (DIAGONAL_COST - 2.0) * Math.min(dx, dz);
    double dy = ty - y;
    double verticalMultiplier = dy > 0 ? .35 : .20;
    return hDist + Math.abs(dy) * verticalMultiplier;
  }

  public static boolean isFloor(Block block) {
    if (block == null) return false;
    Material type = block.getType();
    if (TacticalMovement.hazardous(type)) return false;
    if (TacticalMovement.water(block)) return true;
    double height = TacticalMovement.getCollisionMaxY(block);
    return height > 0.0 && height <= 1.0;
  }

  public static boolean isSolid(Block block) {
    if (block == null) return true;
    Material type = block.getType();
    if (TacticalMovement.hazardous(type)) return false;
    return TacticalMovement.getCollisionMaxY(block) > 0.0;
  }

  public static boolean isPassable(Block block) {
    if (block == null) return false;
    return TacticalMovement.clear(block);
  }

  public static int findStandingY(World world, int x, int y, int z) {
    Block at = TacticalMovement.getBlock(world, x, y, z);
    if (TacticalMovement.water(at)) {
      int surfaceY = y;
      for (int offset = 0; offset <= 12; offset++) {
        Block above = TacticalMovement.getBlock(world, x, y + offset + 1, z);
        if (TacticalMovement.water(above)) {
          surfaceY = y + offset + 1;
        } else {
          break;
        }
      }
      return surfaceY;
    }
    for (int offset = 0; offset <= 4; offset++) {
      int testY = y + offset;
      if (isFloor(TacticalMovement.getBlock(world, x, testY - 1, z))
          && isPassable(TacticalMovement.getBlock(world, x, testY, z))
          && isPassable(TacticalMovement.getBlock(world, x, testY + 1, z))) {
        return testY;
      }
    }
    for (int offset = 1; offset <= 8; offset++) {
      int testY = y - offset;
      if (isFloor(TacticalMovement.getBlock(world, x, testY - 1, z))
          && isPassable(TacticalMovement.getBlock(world, x, testY, z))
          && isPassable(TacticalMovement.getBlock(world, x, testY + 1, z))) {
        return testY;
      }
    }
    return y;
  }

  private static Path buildPath(World world, Node endNode, boolean reachesGoal) {
    List<Waypoint> list = new ArrayList<>();
    Node curr = endNode;
    while (curr != null) {
      list.add(new Waypoint(curr.x, curr.y, curr.z, curr.action));
      curr = curr.parent;
    }
    Collections.reverse(list);

    // Path smoothing: remove redundant intermediate waypoints with clear line of sight
    List<Waypoint> smoothed = smoothPath(world, list);
    return new Path(smoothed, reachesGoal);
  }

  private static List<Waypoint> smoothPath(World world, List<Waypoint> raw) {
    if (raw.size() <= 2) return raw;
    List<Waypoint> smoothed = new ArrayList<>();
    smoothed.add(raw.get(0));
    int current = 0;
    while (current < raw.size() - 1) {
      int furthest = current + 1;
      for (int test = Math.min(raw.size() - 1, current + 4); test > current + 1; test--) {
        Waypoint from = raw.get(current);
        Waypoint to = raw.get(test);
        boolean walking = from.y() == to.y();
        for (int index = current + 1; index <= test && walking; index++) {
          walking = raw.get(index).action() == ActionType.WALK && raw.get(index).y() == from.y();
        }
        if (walking) {
          Location fromLoc = from.toLocation(world);
          Location toLoc = to.toLocation(world);
          Vector dir = toLoc.toVector().subtract(fromLoc.toVector());
          double dist = dir.length();
          if (dist > 0.1 && TacticalMovement.clearWalkingPath(fromLoc, dir, dist)) {
            furthest = test;
            break;
          }
        }
      }
      smoothed.add(raw.get(furthest));
      current = furthest;
    }
    return smoothed;
  }

  public static long pack(int x, int y, int z) {
    return (((long) x & 0x3FFFFFF) << 38) | (((long) z & 0x3FFFFFF) << 12) | ((long) y & 0xFFF);
  }
}

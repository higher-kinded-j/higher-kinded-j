package com.example.league;

/** A remote scoreboard. A call blocks until it answers. */
public interface Scoreboard {
  int pointsFor(String team) throws Exception;
}

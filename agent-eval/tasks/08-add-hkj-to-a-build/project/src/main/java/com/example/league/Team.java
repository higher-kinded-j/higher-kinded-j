package com.example.league;

import java.util.List;

public record Team(String name, Player captain, List<Player> squad) {}

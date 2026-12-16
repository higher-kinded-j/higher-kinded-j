package com.example.grades;

import java.util.List;
import java.util.Map;
import org.higherkindedj.optics.annotations.GenerateFocus;
import org.higherkindedj.optics.annotations.GenerateLenses;

/** A course's marks by student, and its students from best to worst. */
@GenerateLenses
@GenerateFocus
public record Gradebook(String course, Map<String, Integer> marks, List<String> ranking) {}

package com.example.company;

import java.util.List;

public record Department(String name, Employee manager, List<Employee> staff) {}

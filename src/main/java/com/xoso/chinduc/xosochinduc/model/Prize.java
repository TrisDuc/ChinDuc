package com.xoso.chinduc.xosochinduc.model;

import java.util.List;

public class Prize {

    private final String name;
    private final List<String> numbers;

    public Prize(String name, List<String> numbers) {
        this.name = name;
        this.numbers = numbers;
    }

    public String getName() {
        return name;
    }

    public List<String> getNumbers() {
        return numbers;
    }


}

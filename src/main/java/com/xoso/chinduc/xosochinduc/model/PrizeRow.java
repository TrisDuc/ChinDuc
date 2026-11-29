package com.xoso.chinduc.xosochinduc.model;

import java.util.List;

public class PrizeRow {

    private final String name;
    private final List<List<String>> resultsByStation;

    public PrizeRow(String name, List<List<String>> resultsByStation) {
        this.name = name;
        this.resultsByStation = resultsByStation;
    }

    public String getName() {
        return name;
    }

    public List<List<String>> getResultsByStation() {
        return resultsByStation;
    }


}

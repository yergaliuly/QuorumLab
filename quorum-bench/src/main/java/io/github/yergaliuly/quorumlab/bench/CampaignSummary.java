package io.github.yergaliuly.quorumlab.bench;
import java.util.List;

final class CampaignSummary {
    static String status(int requested,List<String> verdicts,boolean finished) {
        if(!finished)return "RUNNING";
        return verdicts.size()==requested && verdicts.stream().allMatch("Ok"::equals)?"COMPLETE":"INCOMPLETE";
    }
}

package cn.axuu.sharding.testmapper;

public class TestStatement {
    private String id;
    private Integer order;
    private String chinese;
    private String english;
    private String soundmark;
    private String courseId;
    private Integer yn = 1;

    public TestStatement() {
    }

    public TestStatement(String id, Integer order, String chinese, String english, String soundmark, String courseId) {
        this.id = id;
        this.order = order;
        this.chinese = chinese;
        this.english = english;
        this.soundmark = soundmark;
        this.courseId = courseId;
        this.yn = 1;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public Integer getOrder() { return order; }
    public void setOrder(Integer order) { this.order = order; }
    public String getChinese() { return chinese; }
    public void setChinese(String chinese) { this.chinese = chinese; }
    public String getEnglish() { return english; }
    public void setEnglish(String english) { this.english = english; }
    public String getSoundmark() { return soundmark; }
    public void setSoundmark(String soundmark) { this.soundmark = soundmark; }
    public String getCourseId() { return courseId; }
    public void setCourseId(String courseId) { this.courseId = courseId; }
    public Integer getYn() { return yn; }
    public void setYn(Integer yn) { this.yn = yn; }
}

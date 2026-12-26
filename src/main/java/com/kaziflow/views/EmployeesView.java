package com.kaziflow.views;

import com.kaziflow.dao.EmployeeDAO;
import com.kaziflow.database.DatabaseManager;
import com.kaziflow.models.Employee;
import com.kaziflow.utils.AsyncTask;
import com.kaziflow.utils.KESFormatter;
import com.kaziflow.utils.SceneManager;
import com.kaziflow.utils.SessionManager;
import com.kaziflow.utils.Toast;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;

import java.sql.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public class EmployeesView {

    private VBox root;
    private ObservableList<Employee> employeeData = FXCollections.observableArrayList();
    private final AttachmentsPanel.Counts employeeFiles = AttachmentsPanel.track(employeeData, com.kaziflow.services.Attachments.Target.EMPLOYEE, Employee::getId);
    private final EmployeeDAO employeeDAO = new EmployeeDAO();
    private static final String CARD = "-fx-background-color:-c-card;-fx-background-radius:12;-fx-border-color:-c-line;-fx-border-radius:12;-fx-border-width:1;";

    public EmployeesView() { buildUI(); }
    public VBox getRoot() { return root; }

    private void buildUI() {
        root = new VBox(0); root.setStyle("-fx-background-color:-c-page;");

        HBox tabBar = new HBox(0);
        tabBar.setStyle("-fx-background-color:-c-card;-fx-border-color:transparent transparent -c-line transparent;-fx-border-width:0 0 1 0;-fx-padding:0 24;");

        Button empTab   = tabBtn("Employee List",  true);
        Button attnTab  = tabBtn("Attendance",     false);
        Button leaveTab = tabBtn("Leave Requests", false);

        StackPane area = new StackPane(); area.setStyle("-fx-background-color:-c-page;"); VBox.setVgrow(area, Priority.ALWAYS);

        VBox empView   = buildEmployeeList();
        VBox attnView  = buildAttendance();
        VBox leaveView = buildLeaveRequests();

        area.getChildren().setAll(empView);
        AsyncTask.run(employeeDAO::findAll, employeeData::setAll, err -> {});

        empTab  .setOnAction(e -> { area.getChildren().setAll(empView);   setActive(empTab, attnTab, leaveTab); AsyncTask.run(employeeDAO::findAll, employeeData::setAll, err -> {}); });
        attnTab .setOnAction(e -> { area.getChildren().setAll(attnView);  setActive(attnTab, empTab, leaveTab); });
        leaveTab.setOnAction(e -> { area.getChildren().setAll(leaveView); setActive(leaveTab, empTab, attnTab); });

        tabBar.getChildren().addAll(empTab, attnTab, leaveTab);
        root.getChildren().addAll(tabBar, area);
    }

    private void setActive(Button a, Button... rest) { applyTab(a,true); for(Button b:rest) applyTab(b,false); }
    private Button tabBtn(String label, boolean active) { Button b=new Button(label); applyTab(b,active); return b; }
    private void applyTab(Button b, boolean active) {
        if(active) b.setStyle("-fx-background-color:transparent;-fx-text-fill:-c-primary-ink;-fx-font-size:13px;-fx-font-weight:bold;-fx-padding:14 16;-fx-border-color:transparent transparent #1b5fd1 transparent;-fx-border-width:0 0 2 0;-fx-cursor:hand;");
        else       b.setStyle("-fx-background-color:transparent;-fx-text-fill:-c-faint;-fx-font-size:13px;-fx-padding:14 16;-fx-border-color:transparent;-fx-cursor:hand;");
    }

    // ═══ TAB 1 · EMPLOYEE LIST ════════════════════════════════════════════════

    private VBox buildEmployeeList() {
        VBox view = new VBox(0); view.setStyle("-fx-background-color:-c-page;");
        Button addBtn = new Button("+ Add Employee");
        addBtn.setStyle("-fx-background-color:#1b5fd1;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:8;-fx-pref-height:38px;-fx-padding:0 18;-fx-cursor:hand;-fx-font-size:13px;");
        addBtn.setOnAction(e -> showAddEditDialog(null));
        view.getChildren().addAll(pageHeader("Employee List","Employees › List",addBtn), buildEmployeeBody());
        return view;
    }

    private VBox buildEmployeeBody() {
        VBox content = new VBox(20); content.setPadding(new Insets(24));
        int total = employeeDAO.getTotalCount();
        double payroll = employeeDAO.getTotalMonthlySalary();
        int markedToday = com.kaziflow.services.PeopleStats.attendanceMarked(java.time.LocalDate.now());
        int checkedIn = com.kaziflow.services.PeopleStats.attendanceCount(java.time.LocalDate.now(), "present") + com.kaziflow.services.PeopleStats.attendanceCount(java.time.LocalDate.now(), "late");

        com.kaziflow.utils.WrapRow stats = statsRow(
            statCard("Total Employees",  String.valueOf(total),                    employeeDAO.getDepartmentsInUse() + (employeeDAO.getDepartmentsInUse() == 1 ? " department" : " departments"), "-c-text"),
            statCard("Checked In Today", markedToday == 0 ? "—" : String.valueOf(checkedIn), markedToday == 0 ? "No attendance recorded today" : (total > 0 ? Math.round(checkedIn * 100.0 / total) + "% of active staff" : "—"), "-c-ok-ink"),
            statCard("Pending Actions",  String.valueOf(com.kaziflow.services.PeopleStats.leaveCount("pending")), "Leave requests awaiting approval", "-c-warn-ink"),
            statCard("Monthly Payroll",  KESFormatter.formatShort(payroll),        "Active staff, per month", "-c-violet-ink")
        );

        com.kaziflow.utils.WrapRow filterBar = new com.kaziflow.utils.WrapRow(10); filterBar.setAlignment(Pos.CENTER_LEFT);
        TextField search = new TextField(); search.setPromptText("Search employees..."); search.getStyleClass().add("search-box"); search.setPrefWidth(280);
        search.textProperty().addListener((obs,o,v)->employeeData.setAll(v.isBlank()?employeeDAO.findAll():employeeDAO.search(v)));
        ComboBox<String> deptCombo = new ComboBox<>();
        deptCombo.getItems().addAll("All Departments","Management","Sales","Workshop","Operations","Finance"); deptCombo.setValue("All Departments"); deptCombo.setPrefHeight(36);
        ComboBox<String> statusCombo = new ComboBox<>();
        statusCombo.getItems().addAll("All Status","Active","On Leave","Inactive"); statusCombo.setValue("All Status"); statusCombo.setPrefHeight(36);
        Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
        Button exportBtn = new Button("⬇ Export Report");
        exportBtn.setStyle("-fx-background-color:-c-card;-fx-border-color:-c-line;-fx-border-radius:6;-fx-background-radius:6;-fx-pref-height:36px;-fx-padding:0 14;-fx-cursor:hand;-fx-font-size:13px;");
        exportBtn.setOnAction(e -> new com.kaziflow.services.ReportExportService().exportCSV(com.kaziflow.services.ReportExportService.ReportType.EMPLOYEES));
        filterBar.getChildren().addAll(search, deptCombo, statusCombo, sp, exportBtn);

        VBox tableCard = new VBox(0); tableCard.setStyle(CARD);
        TableView<Employee> tv = buildEmployeeTable();
        tableCard.getChildren().add(tv);

        content.getChildren().addAll(stats, filterBar, tableCard);
        return content;
    }

    @SuppressWarnings("unchecked")
    private TableView<Employee> buildEmployeeTable() {
        TableView<Employee> tv = new TableView<>();
        tv.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        tv.setPrefHeight(440); tv.setStyle("-fx-background-color:-c-card;"); tv.setItems(employeeData);

        TableColumn<Employee,String> nameCol = new TableColumn<>("EMPLOYEE");
        nameCol.setCellValueFactory(d->new javafx.beans.property.SimpleStringProperty(d.getValue().getName()));
        nameCol.setCellFactory(c->new TableCell<>(){
            @Override protected void updateItem(String n, boolean empty){
                super.updateItem(n,empty); if(empty||n==null){setGraphic(null);return;}
                Employee e=getTableView().getItems().get(getIndex()); HBox row=new HBox(10); row.setAlignment(Pos.CENTER_LEFT);
                StackPane avatar=new StackPane(); Circle circle=new Circle(18); circle.setFill(Color.web("#1b5fd1"));
                Label init=new Label(e.getName().isEmpty()?"?":String.valueOf(e.getName().charAt(0)).toUpperCase()); init.setStyle("-fx-text-fill:white;-fx-font-size:12px;-fx-font-weight:bold;");
                avatar.getChildren().addAll(circle,init);
                VBox info=new VBox(1); Label name=new Label(e.getName()); name.setStyle("-fx-font-weight:bold;-fx-font-size:13px;-fx-text-fill:-c-text;");
                Label num=new Label(e.getEmployeeNumber()!=null?e.getEmployeeNumber():"—"); num.setStyle("-fx-text-fill:-c-faint;-fx-font-size:11px;");
                info.getChildren().addAll(name,num); row.getChildren().addAll(avatar,info); setGraphic(row); setText(null);
            }
        }); nameCol.setPrefWidth(200);

        TableColumn<Employee,String> deptCol = new TableColumn<>("DEPARTMENT");
        deptCol.setCellValueFactory(d->new javafx.beans.property.SimpleStringProperty(d.getValue().getDepartmentName()!=null?d.getValue().getDepartmentName():"—"));
        deptCol.setCellFactory(c->new TableCell<>(){
            @Override protected void updateItem(String dept, boolean empty){
                super.updateItem(dept,empty); if(empty||dept==null){setGraphic(null);return;}
                String[] clrs={"Management:#6a45cf:#ede9fe","Sales:#1b5fd1:#e3f0ff","Workshop:#9a5b00:#fef3c7","Operations:#0b7a53:#dcfce7","Finance:#0891b2:#e0f2fe"};
                String fg="-c-text2", bg="-c-hover";
                for(String cc:clrs){String[]p=cc.split(":");if(dept.equals(p[0])){fg=p[1];bg=p[2];break;}}
                Label badge=new Label(dept); badge.setStyle("-fx-background-color:"+bg+";-fx-text-fill:"+fg+";-fx-font-size:11px;-fx-background-radius:20;-fx-padding:3 10;-fx-font-weight:bold;");
                setGraphic(badge); setText(null);
            }
        }); deptCol.setPrefWidth(130);

        TableColumn<Employee,String> posCol = new TableColumn<>("POSITION");
        posCol.setCellValueFactory(d->new javafx.beans.property.SimpleStringProperty(d.getValue().getPosition()!=null?d.getValue().getPosition():"—")); posCol.setPrefWidth(160);

        TableColumn<Employee,String> contactCol = new TableColumn<>("CONTACT");
        contactCol.setCellValueFactory(d->new javafx.beans.property.SimpleStringProperty(""));
        contactCol.setCellFactory(c->new TableCell<>(){
            @Override protected void updateItem(String s, boolean empty){
                super.updateItem(s,empty); if(empty){setGraphic(null);return;}
                Employee e=getTableView().getItems().get(getIndex()); VBox box=new VBox(1);
                Label phone=new Label(e.getPhone()!=null?e.getPhone():"—"); phone.setStyle("-fx-font-size:12px;-fx-text-fill:-c-text;");
                Label email=new Label(e.getEmail()!=null?e.getEmail():"—"); email.setStyle("-fx-font-size:11px;-fx-text-fill:-c-faint;");
                box.getChildren().addAll(phone,email); setGraphic(box); setText(null);
            }
        }); contactCol.setPrefWidth(190);

        TableColumn<Employee,String> salaryCol = new TableColumn<>("SALARY");
        salaryCol.setCellValueFactory(d->new javafx.beans.property.SimpleStringProperty(KESFormatter.format(d.getValue().getSalary())));
        salaryCol.setCellFactory(c->new TableCell<>(){
            @Override protected void updateItem(String s, boolean empty){
                super.updateItem(s,empty); if(empty||s==null){setText(null);return;}
                Label l=new Label(s); l.setStyle("-fx-font-weight:bold;-fx-font-size:12px;-fx-text-fill:-c-text;"); setGraphic(l); setText(null);
            }
        }); salaryCol.setPrefWidth(120);

        TableColumn<Employee,String> statusCol = new TableColumn<>("STATUS");
        statusCol.setCellValueFactory(d->new javafx.beans.property.SimpleStringProperty(d.getValue().getStatus()!=null?d.getValue().getStatus():"active"));
        statusCol.setCellFactory(c->new TableCell<>(){
            @Override protected void updateItem(String s, boolean empty){
                super.updateItem(s,empty); if(empty||s==null){setGraphic(null);return;}
                String color=s.equals("active")?"-c-ok-ink":"-c-faint";
                Label l=new Label("● "+s.substring(0,1).toUpperCase()+s.substring(1)); l.setStyle("-fx-text-fill:"+color+";-fx-font-size:12px;-fx-font-weight:bold;");
                setGraphic(l); setText(null);
            }
        }); statusCol.setPrefWidth(80);

        TableColumn<Employee,Void> actCol = new TableColumn<>(""); actCol.setPrefWidth(150);
        actCol.setCellFactory(c->new TableCell<>(){
            private final Button editBtn=new Button("✎ Edit");
            private final Button filesBtn=new Button("📎");
            private final HBox box = new HBox(6, editBtn, filesBtn);
            {filesBtn.setStyle("-fx-background-color:-c-card;-fx-border-color:-c-line;-fx-border-radius:5;-fx-background-radius:5;-fx-text-fill:-c-primary-ink;-fx-cursor:hand;-fx-font-size:11px;-fx-padding:4 8;");
             filesBtn.setOnAction(e->{ Employee fe = getTableView().getItems().get(getIndex());
                 AttachmentsPanel.show(com.kaziflow.services.Attachments.Target.EMPLOYEE, fe.getId(), fe.getName(), () -> { employeeFiles.refill(); getTableView().refresh(); }); });
             editBtn.setStyle("-fx-background-color:-c-card;-fx-border-color:-c-line;-fx-border-radius:5;-fx-background-radius:5;-fx-text-fill:-c-text2;-fx-cursor:hand;-fx-font-size:11px;-fx-padding:4 8;");
             editBtn.setOnAction(e->showAddEditDialog(getTableView().getItems().get(getIndex())));
            }
            @Override protected void updateItem(Void v,boolean empty){super.updateItem(v,empty);
                if (empty || getIndex() < 0 || getIndex() >= getTableView().getItems().size()) { setGraphic(null); return; }
                filesBtn.setText(AttachmentsPanel.badge(employeeFiles.getOrDefault(getTableView().getItems().get(getIndex()).getId(), 0)));
                setGraphic(box);}
        });

        tv.getColumns().addAll(nameCol,deptCol,posCol,contactCol,salaryCol,statusCol,actCol);
        return tv;
    }

    // ═══ TAB 2 · ATTENDANCE ══════════════════════════════════════════════════

    /** Attendance is the real screen (a day report from the attendance table; nothing is invented). */
    private VBox buildAttendance() { return new AttendanceView().getRoot(); }

    /** Leave is the real screen (types, balances, approvals by id with a reason; see LeaveService). */
    private VBox buildLeaveRequests() { return new LeaveRequestView().getRoot(); }


    // ═══ SHARED: Add/Edit Employee Dialog ════════════════════════════════════

    private void showAddEditDialog(Employee existing) {
        Dialog<ButtonType> dialog = new Dialog<>();
        com.kaziflow.utils.DialogUtils.makeResizable(dialog);
        dialog.setTitle(existing==null?"Add Employee":"Edit Employee"); dialog.setHeaderText(null);
        dialog.getDialogPane().setStyle("-fx-background-color:-c-card;"); dialog.getDialogPane().setPrefWidth(480);

        GridPane form = new GridPane(); form.setHgap(12); form.setVgap(12); form.setPadding(new Insets(20));
        TextField nameField   = fld("Full Name", existing!=null?existing.getName():"");
        TextField phoneField  = fld("Phone",     existing!=null&&existing.getPhone()!=null?existing.getPhone():"");
        TextField emailField  = fld("Email",     existing!=null&&existing.getEmail()!=null?existing.getEmail():"");
        TextField posField    = fld("Position",  existing!=null&&existing.getPosition()!=null?existing.getPosition():"");
        TextField salaryField = fld("Monthly Salary (KES)", existing!=null?String.valueOf((int)existing.getSalary()):"0");

        ComboBox<String> deptCombo = new ComboBox<>();
        List<String[]> depts = employeeDAO.getDepartments();
        depts.forEach(d->deptCombo.getItems().add(d[0]+":"+d[1]));
        if (!deptCombo.getItems().isEmpty()) deptCombo.setValue(deptCombo.getItems().get(0));
        if (existing!=null) depts.forEach(d->{ if(d[0].equals(String.valueOf(existing.getDepartmentId()))) deptCombo.setValue(d[0]+":"+d[1]); });

        ComboBox<String> typeCombo = new ComboBox<>();
        typeCombo.getItems().addAll("full-time","part-time","contract");
        typeCombo.setValue(existing!=null&&existing.getEmploymentType()!=null?existing.getEmploymentType():"full-time");

        Label validMsg = new Label(""); validMsg.setStyle("-fx-text-fill:-c-bad-ink;-fx-font-size:12px;");

        form.addRow(0, lbl("Full Name *"), nameField,   lbl("Phone"),      phoneField);
        form.addRow(1, lbl("Email"),       emailField,  lbl("Position"),   posField);
        form.addRow(2, lbl("Department"),  deptCombo,   lbl("Type"),       typeCombo);
        form.addRow(3, lbl("Salary"),      salaryField);
        form.add(validMsg, 0, 4, 4, 1);

        dialog.getDialogPane().setContent(form);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button okBtn=(Button)dialog.getDialogPane().lookupButton(ButtonType.OK);
        okBtn.addEventFilter(javafx.event.ActionEvent.ACTION, ev->{
            if(nameField.getText().trim().isEmpty()){validMsg.setText("Employee name is required."); nameField.setStyle(nameField.getStyle()+"-fx-border-color:#c42b3c;"); ev.consume();}
        });

        dialog.showAndWait().ifPresent(result -> {
            if(result==ButtonType.OK) {
                Employee e=existing!=null?existing:new Employee();
                e.setName(nameField.getText().trim()); e.setPhone(phoneField.getText().trim());
                e.setEmail(emailField.getText().trim()); e.setPosition(posField.getText().trim());
                e.setEmploymentType(typeCombo.getValue()); e.setStatus("active");
                try{e.setSalary(Double.parseDouble(salaryField.getText().trim()));}catch(Exception ignored){}
                if(deptCombo.getValue()!=null&&!deptCombo.getValue().isEmpty()){
                    try{e.setDepartmentId(Integer.parseInt(deptCombo.getValue().split(":")[0]));}catch(Exception ignored){}
                }
                boolean ok=existing==null?employeeDAO.save(e):employeeDAO.update(e);
                if(ok) {
                    com.kaziflow.services.AuditLog.log(existing==null?"EMPLOYEE_CREATED":"EMPLOYEE_UPDATED",
                        (existing==null?"New employee: ":"Updated employee: ") + e.getName(), "employees", null);
                    Toast.success(SceneManager.getInstance().getStage(),
                        existing==null?"Employee added":"Employee updated", e.getName());
                    AsyncTask.run(employeeDAO::findAll, employeeData::setAll, err -> {});
                } else {
                    Toast.error(SceneManager.getInstance().getStage(), "Save failed", "Could not save employee record.");
                }
            }
        });
    }

    // ═══ SHARED HELPERS ═══════════════════════════════════════════════════════

    private HBox pageHeader(String title, String breadcrumb, Button action) {
        HBox bar = new HBox(); bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(16,24,16,24));
        bar.setStyle("-fx-background-color:-c-card;-fx-border-color:transparent transparent -c-line transparent;-fx-border-width:0 0 1 0;");
        VBox tb = new VBox(2);
        Label h = new Label(title); h.setStyle("-fx-font-size:22px;-fx-font-weight:bold;-fx-text-fill:-c-text;");
        Label bc = new Label(breadcrumb); bc.setStyle("-fx-text-fill:-c-faint;-fx-font-size:12px;");
        tb.getChildren().addAll(h,bc);
        Region sp = new Region(); HBox.setHgrow(sp,Priority.ALWAYS);
        bar.getChildren().addAll(tb,sp);
        if(action!=null) bar.getChildren().add(action);
        return bar;
    }

    private com.kaziflow.utils.WrapRow statsRow(VBox... cards) {
        com.kaziflow.utils.WrapRow row = new com.kaziflow.utils.WrapRow(16);
        for (VBox c : cards) { row.getChildren().add(c); HBox.setHgrow(c, Priority.ALWAYS); }
        return row;
    }

    private VBox statCard(String label, String value, String note, String color) {
        VBox card = new VBox(6); card.setStyle(CARD+"-fx-padding:20;");
        Label lbl = new Label(label); lbl.setStyle("-fx-text-fill:-c-faint;-fx-font-size:12px;-fx-font-weight:bold;");
        Label val = new Label(value); val.setStyle("-fx-font-size:26px;-fx-font-weight:bold;-fx-text-fill:"+color+";");
        Label nt  = new Label(note);  nt .setStyle("-fx-text-fill:-c-faint;-fx-font-size:12px;");
        card.getChildren().addAll(lbl,val,nt); return card;
    }

    private TextField fld(String prompt, String val) {
        TextField tf = new TextField(val); tf.setPromptText(prompt); tf.setPrefWidth(200);
        tf.setStyle("-fx-pref-height:34px;-fx-background-color:-c-card;-fx-border-color:-c-line;-fx-border-radius:6;-fx-background-radius:6;-fx-font-size:13px;-fx-padding:0 8;");
        return tf;
    }

    private Label lbl(String text) {
        Label l = new Label(text); l.setStyle("-fx-font-size:12px;-fx-font-weight:bold;-fx-text-fill:-c-text2;"); return l;
    }
}

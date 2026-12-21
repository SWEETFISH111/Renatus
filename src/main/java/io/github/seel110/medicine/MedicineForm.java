package io.github.seel110.medicine;

/** 薬の形（調合台で溶かすもので決まる。すり鉢は飲み薬） */
public enum MedicineForm {
    /** 飲み薬（水）：病気向き */
    DRINK("drink"),
    /** 軟膏（蜂蜜）：ケガ向き */
    OINTMENT("ointment"),
    /** 強い薬（アルコール）：効きは強いが副作用が出やすい */
    STRONG("strong");

    public final String id;

    MedicineForm(String id) {
        this.id = id;
    }
}

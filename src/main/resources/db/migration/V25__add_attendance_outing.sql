-- 들어온 학생의 외출 상태(CheckUp-Client#413). 마지막 외출·복귀 시각만 같은 출석 행에 두어 08:00 폐기 때 함께 지운다.
ALTER TABLE attendance ADD COLUMN outing BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE attendance ADD COLUMN last_out_at TIMESTAMPTZ;
ALTER TABLE attendance ADD COLUMN last_returned_at TIMESTAMPTZ;
ALTER TABLE attendance ADD CONSTRAINT ck_attendance_outing_attended CHECK (outing = FALSE OR attended = TRUE);

-- 얼굴 인식 카메라의 방향. ENTRY는 출석·복귀, EXIT는 외출 체크만 한다.
ALTER TABLE face_recognition_session
    ADD COLUMN direction VARCHAR(10) NOT NULL DEFAULT 'ENTRY' CHECK (direction IN ('ENTRY', 'EXIT'));

#!/usr/bin/env python3
"""에뮬레이터에서 장문 문자(LMS·MMS) 한 통을 흉내 낸다 — 진짜 장문 문자는 실기기·통신사가 있어야 온다.

  tools/mms.py "<본문>"                 # 도착 알림 → 1.5초 뒤 보관함에 본문 (보통의 경우)
  tools/mms.py "<본문>" --delay 7.5     # 내려받기가 늦은 경우(리시버의 대기 6초를 넘김) → 보관함 감시 작업이 검사하는지 본다
  tools/mms.py "<본문>" --no-push       # 도착 알림이 앱에 오지 않는 기기를 흉내 낸다 → 보관함 감시 작업만으로 검사되는지 본다
  tools/mms.py --image-only             # 사진만 든 MMS(글자 없음)
  tools/mms.py --delivery-ind           # 보낸 MMS 의 전달 통지(받을 문자 없음)
  adb logcat -d -s "Meomchit:*"         # "장문 문자 도착 알림" → "장문 문자 읽음" → 판정

하는 일은 셋이다.
  1) 통신사의 도착 알림(WAP push, M-Notification.ind)을 텔레포니 프레임워크에 넣는다. 여기부터는 진짜 수신 경로다 —
     시스템이 기본 문자 앱에 WAP_PUSH_DELIVER 를, 이어서 RECEIVE_MMS 를 가진 앱에 WAP_PUSH_RECEIVED 를 보낸다.
  2) 에뮬레이터에는 MMS 서버가 없어 문자 앱이 본문을 못 받는다. 그래서 "문자 앱이 내려받아 넣은 것처럼" 보관함 DB 에
     행을 직접 넣는다. 실제 문자 앱처럼 행을 먼저 넣고 조금 뒤(--gap)에 본문·발신자를 붙인다.
  3) DB 를 직접 쓰면 "보관함이 바뀌었다"는 알림이 나가지 않는다. 실제 문자 앱이 마지막에 행을 한 번 더 고치듯,
     provider 를 거쳐 그 행을 한 번 고쳐 알림을 낸다(보관함 감시 작업 MmsWatchJob 이 이것으로 깬다).

전제(2026-10-13, API 34 google_apis 이미지에서 확인):
  - adb root 가 되는 이미지여야 한다(DB 를 직접 쓴다). Play 스토어 이미지는 안 된다.
  - `adb emu sms pdu <hex>` 는 OK 만 돌려주고 아무 일도 하지 않는다. 그래서 ISms.injectSmsPduForSubscriber 를
    `service call isms 7` 로 부른다 — 7 은 Android 14 의 메서드 순서다(다른 버전이면 ISms.aidl 에서 다시 센다).
    이 호출은 class 1 인 PDU 만 받는다.
  - 문자 앱과 MmsProvider 가 쓰는 DB 는 /data/user/0/… 이다. /data/user_de/0/… 의 같은 이름 파일에 넣으면 provider 에 안 보인다.
  - provider 는 기본 문자 앱이 아닌 호출자의 쓰기를 조용히 버린다. 그래서 3)을 위해 shell 의 WRITE_SMS 앱옵을 켠다
    (에뮬레이터 전용. 되돌리기: adb shell appops set com.android.shell WRITE_SMS default).
    `content` 도구의 --bind 값에는 ':' 를 쓸 수 없어(본문의 http:// 가 깨진다) 본문은 2)처럼 DB 에 직접 넣는다.
  - 시리얼은 환경변수 SERIAL(기본 emulator-5554).
"""
import argparse
import os
import subprocess
import time

SERIAL = os.environ.get("SERIAL", "emulator-5554")
DB = "/data/user/0/com.android.providers.telephony/databases/mmssms.db"


def adb(*args):
    return subprocess.run(["adb", "-s", SERIAL, *args], capture_output=True, text=True)


def text(s):
    """WSP text-string."""
    return s.encode() + b"\x00"


def wap_push(n, mms):
    """포트 2948(WAP push)로 가는 SMS-DELIVER 에 WSP push + MMS PDU 를 담는다."""
    ud = (
        bytes([0x06, 0x05, 0x04, 0x0B, 0x84, 0x23, 0xF0])  # UDH: 포트 9200 → 2948
        + bytes([n & 0xFF, 0x06, 0x01, 0xBE])              # WSP: TID, Push, 헤더 길이 1, application/vnd.wap.mms-message
        + mms
    )
    assert len(ud) <= 140, len(ud)
    return (
        b"\x00\x44"                                        # SMSC 없음, SMS-DELIVER + UDHI
        + b"\x0b\x81" + bytes.fromhex("1010325476F8")      # 발신 01012345678
        + b"\x00\xf5"                                      # PID, DCS(8비트 데이터, class 1)
        + bytes.fromhex("62013121000063")                  # 시각
        + bytes([len(ud)]) + ud
    )


def notification_ind(n):
    frm = b"\x80" + text("01012345678/TYPE=PLMN")
    return wap_push(n, (
        b"\x8c\x82" + b"\x98" + text(f"T{n}") + b"\x8d\x92"  # m-notification-ind, Transaction-ID, MMS 1.2
        + b"\x89" + bytes([len(frm)]) + frm                  # From
        + b"\x8a\x80" + b"\x8e\x02\x01\x2c"                  # Message-Class: personal, Message-Size: 300
        + b"\x88\x04\x81\x02\x0e\x10"                        # Expiry: 3600초 뒤
        + b"\x83" + text(f"http://10.0.2.2:9/mms/{n}")       # Content-Location(받을 곳 없음)
    ))


def delivery_ind(n):
    return wap_push(n, (
        b"\x8c\x86" + b"\x8d\x92"                            # m-delivery-ind, MMS 1.2
        + b"\x8b" + text(f"msgid-{n}@test") + b"\x97" + text("01099998888/TYPE=PLMN")
        + b"\x85\x04\x6a\xcd\x00\x00" + b"\x95\x81"          # Date, Status: Retrieved
    ))


def inject(pdu):
    """ISms.injectSmsPduForSubscriber(subId=1, byte[] pdu, "3gpp", null). byte[] 는 길이 + 4바이트 단위 워드로 싣는다."""
    padded = pdu + b"\x00" * (-len(pdu) % 4)
    words = [str(int.from_bytes(padded[i:i + 4], "little", signed=True)) for i in range(0, len(padded), 4)]
    args = ["shell", "service", "call", "isms", "7", "i32", "1", "i32", str(len(pdu))]
    for w in words:
        args += ["i32", w]
    return adb(*args, "s16", "3gpp", "i32", "0")


def sql(cmd):
    path = "/data/local/tmp/meomchit-mms.sql"
    local = os.path.join(os.environ.get("TMPDIR", "/tmp"), "meomchit-mms.sql")
    with open(local, "w", encoding="utf-8") as f:
        f.write(cmd)
    adb("push", local, path)
    r = adb("shell", f"sqlite3 {DB} < {path}")
    if r.stderr.strip():
        print("  sqlite3:", r.stderr.strip())


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("body", nargs="?", default="[Web발신] [국민은행] 고객님의 계좌가 정지되었습니다. 아래 주소에서 본인 확인을 진행해 주시기 바랍니다. http://kbstarr-login.xyz/verify")
    ap.add_argument("--delay", type=float, default=1.5, help="도착 알림 뒤 보관함에 행이 생기기까지(초)")
    ap.add_argument("--gap", type=float, default=0.15, help="행이 생긴 뒤 본문·발신자가 붙기까지(초)")
    ap.add_argument("--image-only", action="store_true")
    ap.add_argument("--delivery-ind", action="store_true")
    ap.add_argument("--no-push", action="store_true", help="도착 알림을 넣지 않는다")
    a = ap.parse_args()

    adb("root")
    adb("wait-for-device")
    n = int(time.time()) % 100000
    t0 = time.monotonic()
    if not a.no_push:
        r = inject(delivery_ind(n) if a.delivery_ind else notification_ind(n))
        print(f"[{time.monotonic() - t0:5.2f}s] 도착 알림을 넣음 ({r.stdout.strip() or r.stderr.strip()})")
    if a.delivery_ind:
        return

    time.sleep(max(0.0, a.delay - (time.monotonic() - t0)))
    sql(
        "INSERT INTO pdu (thread_id,date,date_sent,msg_box,read,m_id,sub_cs,ct_t,m_cls,m_type,v,m_size,tr_id,seen,text_only,sub_id) "
        f"VALUES (1,strftime('%s','now'),strftime('%s','now')-2,1,0,'mid-{n}',106,'application/vnd.wap.multipart.mixed','personal',132,18,131,'T{n}',0,1,1);\n"
    )
    print(f"[{time.monotonic() - t0:5.2f}s] 보관함에 행")
    time.sleep(a.gap)
    mid = "(SELECT max(_id) FROM pdu WHERE m_type=132)"
    part = (
        f"INSERT INTO part (mid,seq,ct,cid,cl) VALUES ({mid},0,'image/jpeg','<0>','image.jpg');\n" if a.image_only else
        "INSERT INTO part (mid,seq,ct,chset,cid,cl,text) VALUES ({},0,'text/plain',106,'<0>','text.000000.txt','{}');\n".format(mid, a.body.replace("'", "''"))
    )
    sql(
        part
        + f"INSERT INTO addr (msg_id,address,type,charset) VALUES ({mid},'01012345678',137,106);\n"
        + f"INSERT INTO addr (msg_id,address,type,charset) VALUES ({mid},'01099998888',151,106);\n"
        + "DELETE FROM pdu WHERE m_type=130;\n"  # 실제 문자 앱은 내려받은 뒤 도착 알림 행을 지운다
    )
    print(f"[{time.monotonic() - t0:5.2f}s] 본문·발신자")
    adb("shell", "appops", "set", "com.android.shell", "WRITE_SMS", "allow")
    row = adb("shell", f"sqlite3 {DB} 'SELECT max(_id) FROM pdu WHERE m_type=132'").stdout.strip()
    adb("shell", f"su 2000 content update --uri content://mms/{row} --bind seen:i:0")
    print(f"[{time.monotonic() - t0:5.2f}s] 보관함이 바뀌었다는 알림(id={row})")


if __name__ == "__main__":
    main()

#!/bin/bash
# ⑤ — FCM 이 붙기 전까지 **adb 가 서버1 역할을 한다.** 두 에뮬레이터 사이의 다리는 이 Mac 이다.
#
#   tools/push.sh guardian danger  [url] [sender]     # 보호자 AVD 에 DANGER_DETECTED → 알림 → 탭 → G2
#   tools/push.sh child    policy  <domain,...>       # 자녀 AVD 에 POLICY_UPDATE → 정책 적용 → 그 링크가 S5 로 막힌다
#
# 시리얼은 환경변수로 바꾼다: CHILD=emulator-5554 GUARDIAN=emulator-5556 (기본값).
# 페이로드 키는 API_CONTRACT 5절 그대로라 ⑧에서 FCM RemoteMessage.data 로 갈아끼울 때 앱 쪽 파서(PushMessage)가 그대로다.
# 따옴표 규칙(조사 실측): 값에 ? & " 가 들어가면 "'…'" 로 감싼다. 목록은 --esa a,b (String[] → JSON 배열로 변환됨).
set -eu
ADB=${ADB:-adb}
CHILD=${CHILD:-emulator-5554}
GUARDIAN=${GUARDIAN:-emulator-5556}
R=com.meomchit/.dev.DevPushReceiver
A=com.meomchit.dev.PUSH

target=${1:-}; kind=${2:-}
case "$target:$kind" in
  guardian:danger)
    url=${3:-http://kbstarr-verify.tk/login}; sender=${4:-01099998888}
    $ADB -s "$GUARDIAN" shell am broadcast -n $R -a $A \
      --es type DANGER_DETECTED --es childId device-uuid-1234 --es riskLevel DANGER \
      --es url "'$url'" --es sender "$sender" --es eventId "adb-$(date +%s)" \
      --es title "'위험한 링크예요'" --es summaryMessage "'이 링크를 열지 마세요.'" \
      --esa detailReasons "'누구나 공짜로 만들 수 있는 주소예요.,국민은행 공식 주소와 아주 비슷하게 흉내 냈어요.'" \
      | tail -1 ;;
  child:policy)
    domains=${3:?"차단할 도메인(콤마 구분)"}
    $ADB -s "$CHILD" shell am broadcast -n $R -a $A \
      --es type POLICY_UPDATE --esa blockedDomains "$domains" --es blockedSenders '[]' --es strictMode false \
      | tail -1 ;;
  *)
    sed -n '2,8p' "$0"; exit 1 ;;
esac

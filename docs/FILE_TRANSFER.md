# 한글 입력과 파일 전송

인터넷이 없는 대상 PC와 텍스트·파일을 주고받는 기능입니다. 보낼 때는 키보드 입력을, 받을 때는 캡처 화면의 QR 코드를 씁니다. 대상 PC에는 최신 Chrome이나 Edge만 있으면 됩니다.

| 하고 싶은 일 | 메뉴 |
|---|---|
| 한글·영문을 빠르게 입력 | 세로 화면 **입력(Input)** 탭 |
| 대상 PC → 휴대폰으로 텍스트·파일 받기 | 설정 → **QR로 받기** |
| 휴대폰 → 대상 PC로 파일·변경분 보내기 | 설정 → **파일 보내기 · CH9329 설정** |
| CH9329의 USB 제조사명·제품명·시리얼 번호 바꾸기 | 위 화면의 **장치 설정** 탭 |

가로 화면에서는 기능 서랍의 **QR 받기**, **파일 보내기**를 누릅니다.

## 한글 입력

- 대상은 **Windows 한국어 Microsoft IME, 두벌식, 101키 종류 1**이어야 합니다. **영문(A) 상태에서 시작**하고, 끝나면 영문 상태로 돌아옵니다. 앱은 대상의 한/영 상태를 알 수 없습니다.
- **빠르게**를 켜면 CH9329의 응답을 확인하며 쉬지 않고 보내고, 이어지는 한글은 한/영을 한 번만 전환합니다. 글자가 빠지면 끄세요. 키마다 누르고 떼며, 한글은 글자마다 전환합니다.
- 장치가 응답을 돌려주지 않으면 자동으로 고정 간격으로 보냅니다.
- 이모지·한자처럼 키가 없는 문자는 빼고 보냅니다. 그대로 보내려면 **파일 보내기 → 키보드 → 디코더로 보내기**를 쓰세요.
- 대상 PC가 키보드를 인식하지 못했거나 Caps Lock이 켜져 있으면 입력을 시작하지 않습니다.

## QR로 받기

1. 대상 PC에 송신 페이지가 없으면 빈 메모장을 열고 **대상 PC에 QR 송신기 타이핑**을 누릅니다. **파일 보내기** 화면의 **QR 송신기 타이핑**도 같습니다. 약 4,800자를 입력하며, 끝나면 `qr-send.html`로 저장합니다.
2. 대상 PC에서 `qr-send.html`을 열고 텍스트를 쓰거나 파일을 고른 뒤 **시작**을 누릅니다. QR을 두 번 누르면 전체 화면이 됩니다.
3. 앱이 영상에서 QR을 읽습니다. 놓친 프레임은 반복 재생 때 채워집니다.

패널은 제목을 끌어 옮길 수 있고, 패널 밖에서는 마우스와 키보드를 그대로 쓸 수 있습니다. VNC나 WebRTC 서버가 켜져 있어도 됩니다.

## 파일 보내기

1. 처음에는 대상 PC의 빈 메모장에 **빠른 디코더 타이핑**으로 디코더를 입력하고 `decoder.html`로 저장합니다.
2. 대상 PC에서 `decoder.html`을 열고 입력창을 클릭해 둡니다.
3. 파일을 고르고 **전송 준비**, **파일 전송**을 누릅니다. 이미 대상 PC에 있는 텍스트 파일은 **변경분 전송**으로 달라진 부분만 보낼 수 있습니다.

전송하는 동안에는 앱의 다른 마우스·키보드 입력을 무시합니다. 전송이 끝나거나 시작 전 대기 중일 때는 평소처럼 조작할 수 있습니다. 앱을 벗어나면 전송을 중지하고 키를 뗍니다.

이 화면은 CH9329의 응답이 필요합니다. 응답을 돌려주지 않는 장치에서는 연결되지 않습니다.

## 개발 메모

- `serial/SerialSession`: 포트 독점. `UsbDeviceManager.openSession()`으로 얻고, 닫을 때까지 `writeData()`는 `false`를 돌려줍니다.
- `serial/Ch9329Link`: 명령을 보내고 응답을 기다립니다. 키 입력은 응답이 없어도 다시 보내지 않습니다.
- `utils/TextKeyReports`: 텍스트를 키 리포트로 바꿉니다. 테스트의 `FakeKoreanPc`가 두벌식 조합 결과를 확인합니다.
- `video/VideoFrameHub`: 카메라의 프레임 콜백 하나를 VNC/WebRTC와 QR 수신이 나눠 씁니다.
- `hiddesk/`: HID Desk 화면과 `UsbDeviceManager`를 잇습니다. 화면은 연결된 상태로 있지만 포트는 전송 중에만 잡습니다.

HID Desk 화면과 QR 송신 페이지는 원본 저장소에서 가져옵니다. 원본이 바뀌면 다시 실행하세요. 바꿀 위치가 원본에서 사라졌으면 스크립트가 실패합니다.

```bash
python3 tools/hid-desk/import.py ../Web-Virtual-Keyboard/ch9329-android/app/src/main/assets/web
```

```bash
cp ../qr-drop/web/qr-send.html tools/qr-sender/ && node tools/qr-sender/build.js
```

에뮬레이터나 기기에서 실제 화면으로 시험할 수 있습니다. CH9329와 카메라는 가상으로 대체합니다.

```bash
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.package=com.openterface.AOS.hiddesk
```

## 라이선스

| 구성 요소 | 출처 | 라이선스 |
|---|---|---|
| HID Desk 화면, 한글 자판 표 | [Web Virtual Keyboard](https://github.com/wnddud0818/Web-Virtual-Keyboard) | EUPL-1.2 (`app/src/main/assets/hiddesk/LICENSE`), 호환 조항에 따라 AGPL-3.0인 이 앱과 결합 |
| QR 송신 페이지 | [qr-drop](https://github.com/wnddud0818/qr-drop) | 저장소에 라이선스 파일 없음 |
| QR 인식 | [zxing-cpp](https://github.com/zxing-cpp/zxing-cpp) 2.3.0 | Apache-2.0 |

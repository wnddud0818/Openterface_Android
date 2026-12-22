#!/usr/bin/env python3
"""Import the HID Desk pages into the app.

HID Desk is the CH9329 controller of https://github.com/wnddud0818/Web-Virtual-Keyboard (EUPL-1.2).
Its Android assets run here on the serial connection of this app instead of a port of their own;
see com.openterface.AOS.hiddesk. The script copies them, applies the few differences and fails if
a line it wants to change is no longer there.

Usage: tools/hid-desk/import.py <Web-Virtual-Keyboard>/ch9329-android/app/src/main/assets/web
"""
import shutil
import sys
from pathlib import Path

here = Path(__file__).resolve().parent
source = Path(sys.argv[1])
target = here.parents[1] / 'app/src/main/assets/hiddesk'
target.mkdir(parents=True, exist_ok=True)


def patch(name, *changes):
    text = (source / name).read_text(encoding='utf-8')
    for before, after, count in changes:
        found = text.count(before)
        if found != count:
            raise SystemExit(f'{name}: expected {count}x, found {found}x: {before[:90]}')
        text = text.replace(before, after)
    (target / name).write_text(text, encoding='utf-8')


for name in ('transfer.js', 'diff.js', 'decoder-source.js', 'styles.css', 'LICENSE'):
    shutil.copyfile(source / name, target / name)
for name in ('compat.js', 'openterface.css', 'openterface.js'):
    shutil.copyfile(here / name, target / name)

patch('protocol.js',
      # Newer syntax than an old WebView can parse; missing methods are in compat.js.
      ('first ||= error;', 'first = first || error;', 1),
      # Replies reach the page through the app's main thread, which drawing can hold up.
      # HidDeskPort.REPLY_MS has to be longer.
      ('timeout = 1200', 'timeout = 3000', 1))

patch('android-bridge.js',
      ('constructor(device) { this.device = device;',
       'constructor(device) { this.device = device; this.baudRate = device.baudRate;', 1),
      ("    async saveText(name, value, mime)",
       "    baudRateSaved(baudRate) { return invoke('baudRateSaved', { baudRate }); },\n"
       "    async saveText(name, value, mime)", 1))

patch('index.html',
      # The port belongs to the app: no driver of its own, no speed or transport to choose.
      ('<script src="ch340-usb.js" defer></script>\n', '', 1),
      ('<script src="protocol.js" defer></script>',
       '<script src="compat.js" defer></script>\n<script src="protocol.js" defer></script>', 1),
      ('<link rel="stylesheet" href="styles.css">',
       '<link rel="stylesheet" href="styles.css">\n<link rel="stylesheet" href="openterface.css">', 1),
      ('<script src="app.js" defer></script>',
       '<script src="app.js" defer></script>\n<script src="openterface.js" defer></script>', 1),
      ('케이블 연결 <span>↗</span>', '장치 연결 <span>↗</span>', 1),
      ('USB 권한과 장치 목록은 화면 위의 “USB 확인 / 권한”에서 확인하세요. 아래 장치 설정은 케이블 연결과 CH9329 응답 확인 후 변경할 수 있습니다.',
       '아래 설정은 CH9329 안에 저장됩니다. 장치가 연결되고 응답이 확인되면 변경할 수 있습니다.', 1),
      # The app connects with these speeds only.
      ('<option value="19200">19200 bps</option>', '', 1),
      ('<option value="38400">38400 bps</option>', '', 1),
      ('위쪽 “통신 속도”만 바꾸면', '앱의 보율 설정만 바꾸면', 1),
      # The way back: the app reads this page's QR codes from the video.
      ('전체 소스 타이핑 ↗</button></details></div>',
       '전체 소스 타이핑 ↗</button></details></div>\n'
       '          <div class="card"><div class="card-heading"><div><span class="eyebrow">OTHER DIRECTION</span>'
       '<h2>대상 PC에 QR 송신기 준비하기</h2></div></div>'
       '<p class="body-copy">대상 PC의 파일을 이 기기로 가져올 때 씁니다. 화면에 뜬 QR을 앱의 “QR로 받기”가 읽습니다.</p>'
       '<div class="action-row"><button id="typeQrSender" class="primary" data-device>QR 송신기 타이핑 ↗</button></div>'
       '<p class="hint">대상 PC의 빈 메모장을 영문(A) 상태로 선택하세요. 약 4,800자를 입력합니다. '
       '입력이 끝나면 qr-send.html로 저장하고 Chrome / Edge에서 여세요.</p></div>', 1))

patch('app.js',
      ("  $('typeFullDecoder').addEventListener(",
       "  $('typeQrSender').addEventListener('click', () => exclusive('QR 송신기 타이핑', async signal => {\n"
       "    const page = await fetch('../qr/qr-send-installer.html');\n"
       "    if (!page.ok) throw new Error('QR 송신기 파일을 찾지 못했습니다.');\n"
       "    await transmit(await page.text(), signal);\n"
       "    return '대상 편집기에서 qr-send.html로 저장하고 Chrome / Edge로 연 뒤, 앱에서 “QR로 받기”를 여세요.';\n"
       "  }, { caps:true, delay:true }));\n"
       "  $('typeFullDecoder').addEventListener(", 1),
      ("+ (linked === 'usb' ? ' · USB 직접' : '')", '', 1),
      ('      await client.close(); linked = kind;\n',
       "      if (port.baudRate) $('baud').value = String(port.baudRate);\n"
       '      await client.close(); linked = kind;\n', 1),
      ('      await client.saveBaudRate(current, baud);\n',
       '      await client.saveBaudRate(current, baud);\n'
       '      AndroidHid.baudRateSaved(baud).catch(() => {});\n', 1),
      ('위쪽 통신 속도도 ${baud.toLocaleString()}으로 맞춰 두었습니다.',
       '앱의 보율 설정도 ${baud.toLocaleString()}으로 맞춰 두었습니다.', 1),
      ("target + '는 열렸지만 장치 연결 확인을 완료하지 못했습니다. 양쪽 USB 연결과 장치에 저장된 통신 속도·주소를 확인하세요. "
       "속도를 변경한 적이 없다면 기본값은 9600 bps, 주소는 0입니다. ",
       "'장치가 응답하지 않습니다. 양쪽 USB 연결을 확인하고, 앱 설정의 보율을 장치에 저장된 속도와 맞추세요. "
       "속도를 변경한 적이 없는 CH9329 케이블의 기본값은 9600 bps입니다. ", 1))
print('Imported into', target)

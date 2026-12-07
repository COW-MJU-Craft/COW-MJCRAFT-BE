## 📌 프로젝트 소개

---
명지대학교 중앙동아리 **COW**에서 개발 및 운영하는 **'명지공방'** 동아리 웹사이트 입니다.


## 🏗️ 아키텍처

---

### Infra

<img width="4060" height="2456" alt="제목 없는 다이어그램-3" src="https://github.com/user-attachments/assets/e92028c1-1334-47b5-bc72-ea03b1cc1b85" />

### ERD

<img width="3241" height="2110" alt="Image" src="https://github.com/user-attachments/assets/7b7abecd-2c65-421a-bfde-949d01c08864" />


## 🛠️ 기술 스택

---
![Java](https://img.shields.io/badge/Java-21-007396?logo=java&logoColor=white)
![Spring](https://img.shields.io/badge/Spring-4.0.1-6DB33F?logo=spring&logoColor=white)
![Spring Data JPA](https://img.shields.io/badge/Spring%20Data%20JPA-6DB33F?logo=spring&logoColor=white)
![Spring Security](https://img.shields.io/badge/Spring%20Security-6DB33F?logo=springsecurity&logoColor=white)

![Gradle](https://img.shields.io/badge/Gradle-02303A?logo=gradle&logoColor=white)
![MySQL](https://img.shields.io/badge/MySQL-4479A1?logo=mysql&logoColor=white)

![AWS](https://img.shields.io/badge/AWS-232F3E?logo=amazonaws&logoColor=white)
![Amazon RDS](https://img.shields.io/badge/Amazon%20RDS-527FFF?logo=amazonrds&logoColor=white)
![Amazon S3](https://img.shields.io/badge/Amazon%20S3-569A31?logo=amazons3&logoColor=white)
![NGINX](https://img.shields.io/badge/NGINX-009639?logo=nginx&logoColor=white)

![Docker Hub](https://img.shields.io/badge/Docker%20Hub-2496ED?logo=docker&logoColor=white)
![GitHub Actions](https://img.shields.io/badge/GitHub%20Actions-2088FF?logo=githubactions&logoColor=white)

![Git](https://img.shields.io/badge/Git-F05032?logo=git&logoColor=white)
![GitHub](https://img.shields.io/badge/GitHub-181717?logo=github&logoColor=white)
![Notion](https://img.shields.io/badge/Notion-000000?logo=notion&logoColor=white)



## 🧑‍🤝‍🧑 팀원 소개

---

### Back-End

<table>
  <tr>
    <td align="center">
      <a href="https://github.com/yunjin1213">
        <img src="https://avatars.githubusercontent.com/u/166277733?v=4" width="100px" />
      </a>
    </td>
    <td align="center">
      <a href="https://github.com/hanjuhn">
        <img src="https://avatars.githubusercontent.com/u/175488111?v=4" width="100px" />
      </a>
    </td>
    <td align="center">
      <a href="https://github.com/hughryu1125">
        <img src="https://avatars.githubusercontent.com/u/232751753?v=4" width="100px" />
      </a>
    </td>
    <td align="center">
      <a href="https://github.com/baaamk">
        <img src="https://avatars.githubusercontent.com/u/136908616?v=4" width="100px" />
      </a>
    </td>
  </tr>
  <tr>
    <td align="center"><b>김윤진</b></td>
    <td align="center"><b>배한준</b></td>
    <td align="center"><b>유효석</b></td>
    <td align="center"><b>방현우</b></td>
  </tr>
  <tr>
    <td align="center">BE Developer</td>
    <td align="center">BE Developer</td>
    <td align="center">BE Developer</td>
    <td align="center">BE Developer</td>
  </tr>
</table>

---

### Front-End

<table>
  <tr>
    <td align="center">
      <a href="https://github.com/BXXNXXII">
        <img src="https://avatars.githubusercontent.com/u/213723698?v=4" width="100px" />
      </a>
    </td>
  </tr>
  <tr>
    <td align="center"><b>박규빈</b></td>
  </tr>
  <tr>
    <td align="center">FE Developer</td>
  </tr>
</table>

---

### PM

<table>
  <tr>
    <td align="center">
      <a href="https://github.com/ChoiTheCreator">
        <img src="https://avatars.githubusercontent.com/ChoiTheCreator?v=4" width="100px" />
      </a>
    </td>
  </tr>
  <tr>
    <td align="center"><b>최원빈</b></td>
  </tr>
  <tr>
    <td align="center">PM</td>
  </tr>
</table>
# 지원서 전용 비밀번호

기존 관리자 로그인에 더해 지원서 목록·상세·결과 수정·삭제 API에 별도 비밀번호를 요구합니다. 새 관리자 계정이나 등급, DB 마이그레이션은 필요하지 않습니다.

- BE 실행 환경에 `ADMIN_APPLICATION_PIN`을 문자열로 설정합니다. 숫자 6자리로 제한하지 않으며 설정값과 입력값의 앞뒤 공백은 무시합니다. 추측하기 어려운 비밀번호를 사용하고, 실값은 저장소·프론트 환경변수·로그에 넣지 않습니다.
- 값이 없거나 공백뿐이면 지원서 기능만 503으로 차단합니다. 기본 비밀번호나 잠금 우회는 제공하지 않습니다.
- 관리자 인증 후 `POST /api/admin/application-access`에 `{ "pin": "<설정한 비밀번호>" }`를 보내면 `{ token, expiresAt }`을 기존 성공 응답의 `data`로 받습니다.
- 열람 토큰은 `X-Application-Access` 헤더로 전달합니다. 기존 `Authorization: Bearer ...`도 반드시 함께 전달해야 하며, 발급 당시 로그인 토큰에만 유효합니다. 10분 경과·로그인 토큰 갱신·다른 로그인에서는 재입력이 필요합니다.
- 잘못된 PIN은 403, 10분 구간 안에 5회 실패한 뒤의 추가 시도는 429입니다. 공용 PIN이므로 IP·관리자 계정을 바꿔도 같은 제한을 적용합니다. 제한은 기존 인메모리 요청 제한과 같이 단일 서버를 전제하며 재시작 시 초기화됩니다. 다중 인스턴스 운영 전에는 공유 저장소로 옮겨야 합니다.
- PIN을 변경하고 BE를 재시작하면 기존 열람 토큰도 무효화됩니다. 로그아웃 시 FE는 보관하던 열람 토큰과 표시 중인 지원서를 제거합니다. 이미 발급된 첨부파일 서명 URL이나 내려받은 문서는 회수하지 않습니다.
- FE의 지원서 잠금 화면과 BE를 함께 반영해야 합니다. 기존 관리자 로그인·모집 공고 편집·지원자의 본인 지원서 조회는 유지됩니다.

(function () {
  const form = document.getElementById("loginForm");
  const userInput = document.getElementById("username");
  const passInput = document.getElementById("password");
  const rememberChk = document.getElementById("rememberUser");
  const errBox = document.getElementById("loginError");
  const btn = document.getElementById("loginBtn");

  const savedUser = localStorage.getItem("culturemap_admin_username");
  if (savedUser) {
    userInput.value = savedUser;
    rememberChk.checked = true;
    passInput.focus();
  } else {
    userInput.value = "admin";
    userInput.focus();
  }

  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    errBox.classList.add("hidden");
    btn.disabled = true;
    btn.textContent = "로그인 중...";
    try {
      const resp = await fetch("/api/login", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          username: userInput.value.trim(),
          password: passInput.value,
        }),
      });
      const data = await resp.json().catch(() => ({}));
      if (!resp.ok) {
        errBox.textContent = data.message || "로그인에 실패했습니다.";
        errBox.classList.remove("hidden");
        return;
      }
      if (rememberChk.checked) {
        localStorage.setItem("culturemap_admin_username", userInput.value.trim());
      } else {
        localStorage.removeItem("culturemap_admin_username");
      }
      window.location.href = "/";
    } catch (err) {
      errBox.textContent = "서버와 통신할 수 없습니다.";
      errBox.classList.remove("hidden");
    } finally {
      btn.disabled = false;
      btn.textContent = "로그인";
    }
  });
})();

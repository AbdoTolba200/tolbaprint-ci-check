(function () {
  const ids = ["printers", "online", "jobs", "failed", "critical", "warning"];
  const refs = Object.fromEntries(ids.map((id) => [id, document.getElementById(id)]));
  const topMessageEl = document.getElementById("topMessage");

  const overlay = document.getElementById("sweetOverlay");
  const icon = document.getElementById("sweetIcon");
  const title = document.getElementById("sweetTitle");
  const text = document.getElementById("sweetText");
  const confirm = document.getElementById("sweetConfirm");
  const cancel = document.getElementById("sweetCancel");

  function showSweet(type, t, msg, confirmOnly) {
    const themes = {
      success: { bg: "#dcfce7", fg: "#166534", i: "✓" },
      warning: { bg: "#fef3c7", fg: "#92400e", i: "!" },
      error: { bg: "#fee2e2", fg: "#991b1b", i: "✕" },
      info: { bg: "#e0f2fe", fg: "#0c4a6e", i: "i" },
      question: { bg: "#ede9fe", fg: "#5b21b6", i: "?" }
    };
    const th = themes[type] || themes.info;
    icon.textContent = th.i;
    icon.style.background = th.bg;
    icon.style.color = th.fg;
    title.textContent = t;
    text.textContent = msg;
    cancel.style.display = confirmOnly ? "none" : "block";
    overlay.classList.remove("hidden");
  }

  function closeSweet() {
    overlay.classList.add("hidden");
  }

  confirm.addEventListener("click", closeSweet);
  cancel.addEventListener("click", closeSweet);
  overlay.addEventListener("click", (e) => {
    if (e.target === overlay) closeSweet();
  });

  document.getElementById("btnHealth").addEventListener("click", () => {
    showSweet("info", "فحص صحي", "جاري تحليل الحالة الحية للشبكة والطابعات.", true);
  });
  document.getElementById("btnWarn").addEventListener("click", () => {
    showSweet("warning", "تحذير ذكي", "تم رصد إنذار ورق/حبر ويجب المراجعة قبل الطباعة.", false);
  });
  document.getElementById("btnSuccess").addEventListener("click", () => {
    showSweet("success", "مؤشر النجاح", "أغلب المهام الحديثة ناجحة ويمكن المتابعة بثقة.", true);
  });
  document.getElementById("btnPlan").addEventListener("click", () => {
    showSweet("question", "خطة تحسين", "اقترح: تفعيل RAW للطابعات البطيئة وضبط الدرج يدويًا قبل الإرسال.", false);
  });

  function animateNumber(el, to) {
    const from = Number(el.textContent || 0);
    const maxFrames = 24;
    const diff = to - from;
    let frame = 0;
    const timer = setInterval(() => {
      frame += 1;
      const value = Math.round(from + (diff * frame) / maxFrames);
      el.textContent = String(value);
      if (frame >= maxFrames) clearInterval(timer);
    }, 16);
  }

  function render(payload) {
    const data = typeof payload === "string" ? JSON.parse(payload) : payload || {};
    animateNumber(refs.printers, Number(data.printers || 0));
    animateNumber(refs.online, Number(data.online || 0));
    animateNumber(refs.jobs, Number(data.jobs || 0));
    animateNumber(refs.failed, Number(data.failed || 0));
    animateNumber(refs.critical, Number(data.critical || 0));
    animateNumber(refs.warning, Number(data.warning || 0));
    topMessageEl.textContent = data.topMessage || "النظام مستقر بدون رسائل حالية.";
    if (Number(data.critical || 0) > 0) {
      showSweet("warning", "تنبيه فوري", `يوجد ${data.critical} إنذار حرج يحتاج تدخل قبل الطباعة.`, true);
    }
  }

  window.TolbaInteractive = { render, showSweet };
})();

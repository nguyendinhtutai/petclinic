const $ = (selector, parent = document) => parent.querySelector(selector);
const form = (id) => $("#" + id);
const notice = $("#notice");
const dashboard = $("#dashboard");
const loginScreen = $("#login-screen");
const loginNotice = $("#login-notice");
const storefront = $("#storefront");
const customerScreen = $("#customer-dashboard");
const shopStatus = $("#shop-status");
const currency = new Intl.NumberFormat("vi-VN", { style: "currency", currency: "VND" });
const clock = new Intl.DateTimeFormat("vi-VN", { hour: "2-digit", minute: "2-digit", timeZone: "Asia/Ho_Chi_Minh" });
let session;
let loginRole = "CUSTOMER";
let registering = false;
let calendarVersion = 0;
let qrUrl;
let selectionVersion = 0;
let loadVersion = 0;

function element(tag, text, className) {
  const result = document.createElement(tag);
  if (text !== undefined) result.textContent = text;
  if (className) result.className = className;
  return result;
}

function message(text, error = false) {
  const target = loginScreen.open ? loginNotice
    : !customerScreen.hidden ? $("#customer-notice")
    : !shopStatus.hidden ? $("#shop-status-notice")
    : dashboard.hidden ? $("#store-notice") : notice;
  target.textContent = text;
  target.hidden = !text;
  target.dataset.error = String(error);
}

async function api(path, { method = "GET", body, binary = false } = {}) {
  const headers = {};
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (session && method !== "GET" && method !== "HEAD") headers["X-CSRF-Token"] = session.csrfToken;
  const response = await fetch("/api" + path, {
    method, headers, credentials: "same-origin", cache: "no-store",
    body: body === undefined ? undefined : JSON.stringify(body)
  });
  if (!response.ok) {
    const data = await response.json().catch(() => ({}));
    if (response.status === 401 && session && path !== "/auth/login") {
      session = undefined;
      dashboard.hidden = true;
      customerScreen.hidden = true;
      shopStatus.hidden = true;
      location.reload();
    }
    throw Object.assign(new Error(data.message || "Yêu cầu thất bại."), { status: response.status, code: data.error });
  }
  return binary ? response.blob() : response.status === 204 ? null : response.json();
}

function value(target, name) {
  return target.elements.namedItem(name).value;
}

function options(select, values, label) {
  const previous = select.value;
  select.replaceChildren(new Option("Chọn…", ""));
  for (const item of values) select.add(new Option(label(item), item.id));
  if (values.some((item) => String(item.id) === previous)) select.value = previous;
}

function action(text, handler, css = "secondary") {
  const button = element("button", text, css);
  button.type = "button";
  button.addEventListener("click", () => run(handler, button));
  return button;
}

function records(target, data, row, empty = "Chưa có dữ liệu.") {
  target.replaceChildren();
  if (!data.length) target.append(element("p", empty));
  for (const item of data) {
    const card = element("div", undefined, "record");
    card.append(...row(item));
    target.append(card);
  }
}

async function run(task, button) {
  if (button) button.disabled = true;
  message("");
  try {
    await task();
  } catch (error) {
    message(error.message || "Không kết nối được với phòng khám.", true);
  } finally {
    if (button && button.id !== "book-button") button.disabled = false;
  }
}

function onSubmit(id, handler) {
  form(id).addEventListener("submit", (event) => {
    event.preventDefault();
    run(() => handler(event.currentTarget || form(id)), event.submitter);
  });
}

async function loadOwners(q = "") {
  const [all, found, types] = await Promise.all([
    api("/owners"), q ? api("/owners?q=" + encodeURIComponent(q)) : null, api("/pets/types")
  ]);
  records($("#owner-list"), found ?? all, (owner) => [
    element("strong", owner.name),
    element("span", owner.phone + " · " + owner.address)
  ], "Không tìm thấy chủ nuôi.");
  options(form("pet-add").elements.ownerId, all, (owner) => owner.name);
  options(form("pet-add").elements.typeId, types, (type) => type.name);
}

async function loadVets() {
  records($("#vet-list"), await api("/vets"), (vet) => [
    element("strong", vet.name), element("span", vet.specialties.join(", "))
  ]);
}

async function showPet(code) {
  const data = await api("/pet-details/" + encodeURIComponent(code.trim().toUpperCase()));
  const detail = $("#pet-detail");
  detail.replaceChildren(
    element("h2", data.pet.name + " · " + data.pet.petCode),
    element("p", "Ngày sinh " + data.pet.birthDate),
    element("p", "Chủ nuôi " + data.owner.name + " · " + data.owner.phone + " · " + data.owner.address),
    element("h2", "Lịch sử khám")
  );
  if (!data.visitsAvailable) detail.append(element("p", "Lịch sử khám hiện không khả dụng.", "warning"));
  else if (data.visits.length) {
    const list = element("ul");
    for (const visit of data.visits) list.append(element("li", visit.visitDate + " · " + visit.description));
    detail.append(list);
  } else detail.append(element("p", "Chưa có lượt khám."));
  detail.hidden = false;
}

async function loadPets() {
  records($("#pet-list"), await api("/pets"), (pet) => [
    element("strong", pet.name + " · " + pet.petCode),
    action("Xem hồ sơ", () => showPet(pet.petCode))
  ]);
}

function invalidateSlots() {
  selectionVersion += 1;
  $("#slot-field").hidden = true;
  $("#slots").replaceChildren();
  $("#book-button").disabled = true;
}

async function appointmentHistory() {
  const pet = form("booking").elements.petId.value;
  const target = $("#appointment-list");
  if (!pet) {
    target.replaceChildren(element("p", "Chọn thú cưng để xem lịch."));
    return;
  }
  const history = await api("/appointments?petId=" + pet);
  if (pet !== form("booking").elements.petId.value) return;
  records(target, history, (booking) => {
    const entry = [element("strong", booking.startTime.slice(0, 10) + " · " + clock.format(new Date(booking.startTime))),
      element("span", statuses[booking.status])];
    if (booking.status === "BOOKED") entry.push(action("Hủy lịch", async () => {
      await api("/appointments/" + booking.id, { method: "PATCH", body: { status: "CANCELLED" } });
      invalidateSlots();
      await appointmentHistory();
      message("Đã hủy lịch.");
    }));
    return entry;
  }, "Thú cưng chưa có lịch hẹn.");
}

async function loadBooking() {
  const booking = form("booking");
  const [pets, vets] = await Promise.all([api("/pets"), api("/vets")]);
  options(booking.elements.petId, pets, (pet) => pet.name + " · " + pet.petCode);
  options(booking.elements.vetId, vets, (vet) => vet.name);
  if (!booking.elements.date.value) {
    booking.elements.date.value = new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Ho_Chi_Minh" }).format(new Date());
  }
  invalidateSlots();
  await appointmentHistory();
}

async function slots() {
  const booking = form("booking");
  if (!booking.reportValidity()) return;
  const query = new URLSearchParams({ petId: value(booking, "petId"), vetId: value(booking, "vetId"), date: value(booking, "date") });
  const pending = ++selectionVersion;
  const values = await api("/appointments/available?" + query);
  if (pending !== selectionVersion) return;
  const target = $("#slots");
  target.replaceChildren();
  $("#book-button").disabled = true;
  for (const item of values) {
    const label = element("label", undefined, "slot");
    const input = element("input");
    input.type = "radio";
    input.name = "startTime";
    input.value = item.startTime;
    input.disabled = !item.available;
    input.addEventListener("change", () => { $("#book-button").disabled = false; });
    label.title = item.available ? "Còn trống" : "Đã có lịch";
    label.append(input, element("span", clock.format(new Date(item.startTime))));
    target.append(label);
  }
  $("#slot-field").hidden = false;
}

async function visitOptions() {
  const invoice = form("invoice");
  const pet = value(invoice, "petId");
  options(invoice.elements.visitId, [], () => "");
  if (!pet) return;
  const visits = await api("/visits?petId=" + pet);
  if (pet !== value(invoice, "petId")) return;
  options(invoice.elements.visitId, visits, (visit) => "#" + visit.id + " · " + visit.visitDate + " · " + visit.description);
}

function showTotal() {
  const total = Array.from($("#prices").querySelectorAll("input")).reduce(
    (sum, input) => sum + (Number(input.value) || 0) * Number(input.dataset.unitPrice), 0);
  $("#invoice-total").textContent = "Tổng dự kiến " + currency.format(total);
}

async function loadBilling() {
  const [pets, prices] = await Promise.all([api("/pets"), api("/prices")]);
  options(form("invoice").elements.petId, pets, (pet) => pet.name + " · " + pet.petCode);
  const target = $("#prices");
  target.replaceChildren();
  for (const price of prices) {
    const label = element("label", undefined, "price-row");
    const input = element("input");
    input.type = "number";
    input.min = "0";
    input.max = "1000";
    input.value = "0";
    input.dataset.priceId = price.id;
    input.dataset.unitPrice = price.unitPrice;
    input.addEventListener("input", showTotal);
    label.append(element("span", price.name + " · " + currency.format(price.unitPrice)), input);
    target.append(label);
  }
  showTotal();
  await visitOptions();
}

function showInvoice(invoice) {
  const target = $("#invoice-result");
  target.replaceChildren(
    element("h2", "Hóa đơn #" + invoice.id),
    element("p", invoice.ownerName + " · " + invoice.petName),
    element("p", "Tổng tiền " + currency.format(invoice.total)),
    action("Tải PDF", async () => {
      const blob = await api("/invoices/" + invoice.id + "/pdf", { binary: true });
      const url = URL.createObjectURL(blob);
      const link = element("a");
      link.href = url;
      link.download = "hoa-don-" + invoice.id + ".pdf";
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    })
  );
  target.hidden = false;
}

const statuses = { BOOKED: "Đã đặt", CANCELLED: "Đã hủy", COMPLETED: "Đã khám" };

async function loadCustomerPets() {
  const pets = await api("/customer/pets");
  records($("#customer-pets"), pets, (pet) => [
    element("strong", pet.name),
    element("span", pet.petCode + " · Ngày sinh " + pet.birthDate),
    action("Xem lịch khám", async () => {
      const current = ++calendarVersion;
      $("#customer-appointments").hidden = true;
      const appointments = await api("/customer/pets/" + encodeURIComponent(pet.petCode) + "/appointments");
      if (current !== calendarVersion) return;
      $("#customer-calendar-title").textContent = "Lịch khám của " + pet.name;
      records($("#customer-calendar"), appointments, (item) => [
        element("strong", new Intl.DateTimeFormat("vi-VN", {
          dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Ho_Chi_Minh"
        }).format(new Date(item.startTime))),
        element("span", statuses[item.status] ?? item.status)
      ], "Thú cưng chưa có lịch khám.");
      $("#customer-appointments").hidden = false;
    })
  ], "Tài khoản chưa có thú cưng. Bạn có thể liên hệ phòng khám để thêm hồ sơ.");
}

async function loadShopReviews() {
  const shops = await api("/auth/pending-shops");
  records($("#shop-list"), shops, (shop) => [
    element("strong", shop.displayName),
    element("span", shop.username),
    action("Duyệt", async () => {
      if (!window.confirm("Cấp quyền quản lý phòng khám cho " + shop.displayName + "?")) return;
      await api("/auth/pending-shops/" + encodeURIComponent(shop.username), { method: "POST" });
      await loadShopReviews();
      message("Đã duyệt tài khoản shop.");
    })
  ], "Chưa có yêu cầu đăng ký.");
}

const views = { home: async () => {}, owners: loadOwners, vets: loadVets, pets: loadPets, appointments: loadBooking,
  billing: loadBilling, "shop-review": loadShopReviews };

async function navigate() {
  if (dashboard.hidden) return;
  const anchor = location.hash.slice(1);
  const name = Object.hasOwn(views, anchor) && (anchor !== "shop-review" || session.administrator) ? anchor : "home";
  const current = ++loadVersion;
  for (const section of document.querySelectorAll(".panel")) section.hidden = section.id !== name;
  for (const link of dashboard.querySelectorAll("nav a")) {
    if (link.hash === "#" + name) link.setAttribute("aria-current", "page");
    else link.removeAttribute("aria-current");
  }
  message("");
  try {
    await views[name]();
  } catch (error) {
    if (current === loadVersion) message(error.message, true);
  }
}

async function enterDashboard(identity) {
  session = identity;
  if (loginScreen.open) loginScreen.close();
  storefront.hidden = true;
  $("#public-nav").hidden = true;
  customerScreen.hidden = identity.role !== "CUSTOMER";
  shopStatus.hidden = identity.role !== "SHOP" || identity.approved;
  dashboard.hidden = identity.role !== "SHOP" || !identity.approved;
  $("#shop-review-link").hidden = !identity.administrator;
  $(".brand").href = dashboard.hidden ? "#" : "#home";
  form("logout-form").hidden = false;
  $("#staff-name").textContent = identity.username;
  if (!customerScreen.hidden) await run(loadCustomerPets);
  if (!dashboard.hidden) await navigate();
}

async function restoreSession() {
  try {
    await enterDashboard(await api("/auth/session"));
  } catch (error) {
    if (error.status !== 401) message("Không thể kiểm tra phiên. Bạn có thể thử đăng nhập.", true);
  }
}

function loginMode(registration) {
  registering = registration;
  const shop = loginRole === "SHOP";
  const signup = shop ? "Đăng ký shop" : "Tạo tài khoản người dùng";
  const signin = shop ? "Đăng nhập shop" : "Đăng nhập người dùng";
  $("#login-title").textContent = registration ? signup : signin;
  $("#login-hint").textContent = shop ? "Quản lý hồ sơ, lịch hẹn và hóa đơn của phòng khám."
    : "Xem thú cưng và lịch khám của bạn.";
  $("#login-submit").textContent = registration ? signup : "Đăng nhập";
  $("#toggle-registration").textContent = registration ? "Đã có tài khoản? Đăng nhập" : signup;
  const target = form("login-form");
  target.elements.password.autocomplete = registration ? "new-password" : "current-password";
  target.elements.password.minLength = registration ? 12 : 0;
  target.elements.password.placeholder = registration ? "Ít nhất 12 ký tự" : "";
  if (registration) target.elements.username.pattern = "[a-zA-Z0-9][a-zA-Z0-9._\\-]{2,79}";
  else target.elements.username.removeAttribute("pattern");
  $("#registration-fields").hidden = !registration;
  $("#registration-name-label span").textContent = shop ? "Tên shop" : "Họ và tên";
  target.elements.displayName.required = registration;
  for (const label of target.querySelectorAll("[data-customer-field]")) {
    label.hidden = shop;
    label.querySelector("input").required = registration && !shop;
  }
  loginNotice.hidden = true;
}

for (const button of document.querySelectorAll("[data-login-role]")) {
  button.addEventListener("click", () => {
    loginRole = button.dataset.loginRole;
    form("login-form").reset();
    loginMode(false);
    loginScreen.showModal();
    $("#login-username").focus();
  });
}
$("#close-login").addEventListener("click", () => loginScreen.close());
$("#toggle-registration").addEventListener("click", () => loginMode(!registering));
loginScreen.addEventListener("close", () => form("login-form").reset());

onSubmit("login-form", async (target) => {
  const body = { role: loginRole, username: value(target, "username").trim(), password: value(target, "password") };
  try {
    if (registering) {
      body.displayName = value(target, "displayName").trim();
      if (loginRole === "CUSTOMER") {
        body.phone = value(target, "phone").trim();
        body.address = value(target, "address").trim();
      }
      await api("/auth/register", { method: "POST", body });
      loginMode(false);
      message(loginRole === "SHOP" ? "Đã gửi đăng ký shop. Bạn có thể đăng nhập để xem trạng thái."
        : "Đã tạo tài khoản. Bạn có thể đăng nhập ngay.");
      $("#login-password").focus();
    } else {
      await enterDashboard(await api("/auth/login", { method: "POST", body }));
    }
  } finally {
    target.elements.password.value = "";
  }
});
onSubmit("logout-form", async () => {
  await api("/auth/logout", { method: "POST" });
  history.replaceState(null, "", location.pathname + location.search);
  location.reload();
});
onSubmit("owner-search", (target) => loadOwners(value(target, "q")));
onSubmit("owner-add", async (target) => {
  await api("/owners", { method: "POST", body: Object.fromEntries(new FormData(target)) });
  target.reset();
  await loadOwners(value(form("owner-search"), "q").trim());
  message("Đã thêm chủ nuôi.");
});
onSubmit("pet-add", async (target) => {
  const data = Object.fromEntries(new FormData(target));
  data.typeId = Number(data.typeId);
  data.ownerId = Number(data.ownerId);
  const pet = await api("/pets", { method: "POST", body: data });
  target.reset();
  const result = $("#pet-qr");
  result.replaceChildren(element("h2", "Đã thêm " + pet.name), element("p", "Mã thú cưng " + pet.petCode));
  result.hidden = false;
  const image = element("img");
  image.alt = "Mã QR của " + pet.name;
  const blob = await api("/pets/" + pet.petCode + "/qr", { binary: true });
  if (qrUrl) URL.revokeObjectURL(qrUrl);
  qrUrl = URL.createObjectURL(blob);
  image.src = qrUrl;
  result.append(image);
});
onSubmit("pet-search", (target) => showPet(value(target, "code")));
$("#load-slots").addEventListener("click", () => run(slots, $("#load-slots")));
form("booking").addEventListener("change", (event) => {
  if (event.target.name === "startTime") return;
  invalidateSlots();
  if (event.target.name === "petId") run(appointmentHistory);
});
onSubmit("booking", async (target) => {
  const startTime = value(target, "startTime");
  if (!startTime) return;
  try {
    await api("/appointments", { method: "POST", body: {
      petId: Number(value(target, "petId")), vetId: Number(value(target, "vetId")), startTime
    } });
    await slots();
    await appointmentHistory();
    message("Đã đặt lịch thành công.");
  } catch (error) {
    if (error.code === "SLOT_CONFLICT") await slots().catch(() => invalidateSlots());
    else $("#book-button").disabled = false;
    throw error;
  }
});
form("invoice").elements.petId.addEventListener("change", () => run(visitOptions));
onSubmit("invoice", async (target) => {
  const items = Array.from($("#prices").querySelectorAll("input"))
    .map((input) => ({ priceId: Number(input.dataset.priceId), quantity: Number(input.value) }))
    .filter((item) => item.quantity > 0);
  if (!items.length) throw new Error("Chọn số lượng cho ít nhất một dịch vụ.");
  showInvoice(await api("/invoices", { method: "POST", body: { visitId: Number(value(target, "visitId")), items } }));
  message("Đã lập hóa đơn.");
});
onSubmit("invoice-find", async (target) => showInvoice(await api("/invoices/" + value(target, "id"))));
window.addEventListener("hashchange", navigate);
window.addEventListener("pageshow", (event) => {
  if (event.persisted && session) location.reload();
});
restoreSession();

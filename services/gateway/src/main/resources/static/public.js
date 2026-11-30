const status = document.querySelector("#public-status");
const profile = document.querySelector("#public-profile");
const code = new URLSearchParams(location.search).get("code");
const workspace = new URLSearchParams(location.search).get("workspace");

function add(tag, content, parent = profile) {
  const element = document.createElement(tag);
  element.textContent = content;
  parent.append(element);
}

try {
  if (!code || !/^PET-[0-9]{6,19}$/.test(code)) throw new Error("Mã thú cưng không hợp lệ.");
  if (workspace !== null && !/^[a-f0-9]{32}$/.test(workspace)) throw new Error("Mã shop không hợp lệ.");
  const scope = workspace ? "/workspaces/" + workspace : "";
  const proof = workspace ? "?proof=" + encodeURIComponent(new URLSearchParams(location.search).get("proof") ?? "") : "";
  const response = await fetch("/api/public" + scope + "/pets/" + encodeURIComponent(code) + proof);
  const data = await response.json();
  if (!response.ok) throw new Error(data.message || "Không tải được hồ sơ.");
  add("h2", data.pet.name);
  const facts = document.createElement("dl");
  facts.className = "booking-details";
  profile.append(facts);
  for (const [label, value] of [
    ["Mã thú cưng", data.pet.petCode],
    ["Ngày sinh", data.pet.birthDate.split("-").reverse().join("/")],
    ["Tên chủ nuôi", data.ownerName],
    ["Loài", data.species],
    ["Giống", data.pet.breed]
  ]) {
    add("dt", label, facts);
    add("dd", value || "Chưa cập nhật", facts);
  }
  add("h2", "Lịch sử khám");
  if (!data.visitsAvailable) {
    add("p", data.visits.length ? "Một phần lịch sử khám chưa tải được." : "Lịch sử khám hiện không khả dụng.");
    profile.lastElementChild.className = "warning";
  }
  if (data.visits.length) {
    const list = document.createElement("ul");
    profile.append(list);
    for (const visit of data.visits) add("li", visit.visitDate + " · " + visit.description, list);
  } else if (data.visitsAvailable) {
    add("p", "Chưa có lượt khám.");
  }
  status.hidden = true;
  profile.hidden = false;
} catch (error) {
  status.textContent = error.message;
  status.className = "warning";
}

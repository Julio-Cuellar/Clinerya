export function getAge(dateOfBirth?: string) {
  if (!dateOfBirth) return undefined;
  const dateOnly = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateOfBirth);
  const dob = dateOnly
    ? new Date(Number(dateOnly[1]), Number(dateOnly[2]) - 1, Number(dateOnly[3]))
    : new Date(dateOfBirth);
  if (Number.isNaN(dob.getTime())) return undefined;
  if (
    dateOnly &&
    (dob.getFullYear() !== Number(dateOnly[1]) ||
      dob.getMonth() !== Number(dateOnly[2]) - 1 ||
      dob.getDate() !== Number(dateOnly[3]))
  ) return undefined;

  const today = new Date();
  let age = today.getFullYear() - dob.getFullYear();
  const hasHadBirthdayThisYear =
    today.getMonth() > dob.getMonth() || (today.getMonth() === dob.getMonth() && today.getDate() >= dob.getDate());
  if (!hasHadBirthdayThisYear) age -= 1;

  return age;
}
